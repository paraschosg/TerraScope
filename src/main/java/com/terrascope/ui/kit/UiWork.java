package com.terrascope.ui.kit;

import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.core.Threads;
import com.terrascope.service.TerraScopeException;
import com.terrascope.ui.shell.Toasts;

import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The standard way to do blocking work for a screen: run it off the JavaFX thread
 * ({@link Threads#io()}), come back on the JavaFX thread with the result or the failure.
 *
 * <pre>
 *   work.run(() -&gt; ui.app().history().scans(), this::showScans, ui.toasts());
 * </pre>
 *
 * Failures: a {@link TerraScopeException} becomes an error toast with its message and advice;
 * anything else is logged with its stack trace and shown as {@link Problem#UNEXPECTED_MESSAGE}.
 * Closing a {@link Handle} (or the {@link Scope}) guarantees that no callback runs afterwards,
 * which is what a view needs in {@code dispose()}. Callbacks are skipped silently after a cancel.
 *
 * <p>Every method may be called from any thread; callbacks always run on the JavaFX thread.
 */
public final class UiWork {

    private static final System.Logger LOG = System.getLogger(UiWork.class.getName());

    /** Blocking work that returns a value. */
    @FunctionalInterface
    public interface Work<T> {
        T call() throws Exception;
    }

    /** Blocking work without a result. */
    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }

    /** A piece of work in flight. Closing it cancels the callbacks (and interrupts the work). */
    public interface Handle extends Subscription {
        /** True once a callback ran or the handle was closed. */
        boolean done();
    }

    private UiWork() {
    }

    /** Runs {@code work} on {@link Threads#io()}; exactly one of the callbacks runs, on the JavaFX thread. */
    public static <T> Handle run(Work<T> work, Consumer<? super T> onSuccess, Consumer<? super Problem> onFailure) {
        return submit(Threads.io(), work, onSuccess, onFailure);
    }

    /** As {@link #run(Work, Consumer, Consumer)}; failures become an error toast. */
    public static <T> Handle run(Work<T> work, Consumer<? super T> onSuccess, Toasts toasts) {
        return run(work, onSuccess, problem -> toast(toasts, problem));
    }

    /** Work without a result; {@code onDone} may be null. */
    public static Handle run(Action action, Runnable onDone, Toasts toasts) {
        return run(() -> {
            action.run();
            return Boolean.TRUE;
        }, ignored -> {
            if (onDone != null) {
                onDone.run();
            }
        }, toasts);
    }

    /** CPU-bound work (statistics, filtering) on {@link Threads#cpu()}. */
    public static <T> Handle compute(Work<T> work, Consumer<? super T> onSuccess, Consumer<? super Problem> onFailure) {
        return submit(Threads.cpu(), work, onSuccess, onFailure);
    }

    /** Shows a problem as an error toast; unexpected problems also carry no advice beyond retry. */
    public static void toast(Toasts toasts, Problem problem) {
        toasts.error(problem.message(), problem.advice());
    }

    private static <T> Handle submit(ExecutorService executor, Work<T> work, Consumer<? super T> onSuccess,
                                     Consumer<? super Problem> onFailure) {
        Objects.requireNonNull(work);
        Objects.requireNonNull(onSuccess);
        Objects.requireNonNull(onFailure);
        Task<T> task = new Task<>(work, onSuccess, onFailure);
        task.future = executor.submit(task::execute);
        return task;
    }

    private static final class Task<T> implements Handle {
        private final Work<T> work;
        private final Consumer<? super T> onSuccess;
        private final Consumer<? super Problem> onFailure;
        private final AtomicBoolean finished = new AtomicBoolean();
        private volatile Future<?> future;

        Task(Work<T> work, Consumer<? super T> onSuccess, Consumer<? super Problem> onFailure) {
            this.work = work;
            this.onSuccess = onSuccess;
            this.onFailure = onFailure;
        }

        void execute() {
            T value;
            try {
                value = work.call();
            } catch (CancellationException | InterruptedException cancelled) {
                return;
            } catch (Throwable failure) {
                Problem problem = Problem.of(failure);
                if (problem.unexpected()) {
                    LOG.log(Level.ERROR, "Background work failed", Problem.unwrap(failure));
                }
                Fx.later(() -> {
                    if (finished.compareAndSet(false, true)) {
                        onFailure.accept(problem);
                    }
                });
                return;
            }
            Fx.later(() -> {
                if (finished.compareAndSet(false, true)) {
                    try {
                        onSuccess.accept(value);
                    } catch (RuntimeException e) {
                        LOG.log(Level.ERROR, "Showing the result of background work failed", e);
                        onFailure.accept(Problem.of(e));
                    }
                }
            });
        }

        @Override
        public boolean done() {
            return finished.get();
        }

        @Override
        public void close() {
            if (finished.compareAndSet(false, true)) {
                Future<?> running = future;
                if (running != null) {
                    running.cancel(true);
                }
            }
        }
    }

    /**
     * Tracks the work of one view so that {@code dispose()} cancels all of it with one call.
     * Starting work on a closed scope returns an already closed handle.
     */
    public static final class Scope implements AutoCloseable {
        private final List<Handle> handles = new ArrayList<>();
        private final Toasts toasts;
        private boolean closed;

        /** @param toasts where failures go for the overloads without a failure callback */
        public Scope(Toasts toasts) {
            this.toasts = Objects.requireNonNull(toasts);
        }

        public <T> Handle run(Work<T> work, Consumer<? super T> onSuccess) {
            return track(UiWork.run(work, onSuccess, toasts));
        }

        public <T> Handle run(Work<T> work, Consumer<? super T> onSuccess, Consumer<? super Problem> onFailure) {
            return track(UiWork.run(work, onSuccess, onFailure));
        }

        public Handle run(Action action, Runnable onDone) {
            return track(UiWork.run(action, onDone, toasts));
        }

        public <T> Handle compute(Work<T> work, Consumer<? super T> onSuccess) {
            return track(UiWork.compute(work, onSuccess, problem -> toast(toasts, problem)));
        }

        private synchronized Handle track(Handle handle) {
            if (closed) {
                handle.close();
                return handle;
            }
            handles.removeIf(Handle::done);
            handles.add(handle);
            return handle;
        }

        /** Cancels everything started through this scope. Idempotent. */
        @Override
        public synchronized void close() {
            closed = true;
            handles.forEach(Handle::close);
            handles.clear();
        }
    }
}
