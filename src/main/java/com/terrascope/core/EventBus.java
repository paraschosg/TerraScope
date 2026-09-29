package com.terrascope.core;

import com.terrascope.core.Events.AppEvent;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Announces facts ({@link Events}) to whoever subscribed. Thread-safe.
 *
 * <p>{@link #publish} never blocks and never runs handlers on the caller's thread: events are
 * delivered in publication order on one dispatcher thread. Handlers must be quick and must hop to
 * the JavaFX thread themselves (see {@link Fx#on}). A handler that throws is logged and skipped.
 * Publishing from inside a handler is allowed.
 */
public final class EventBus implements AutoCloseable {

    private static final Logger LOG = System.getLogger(EventBus.class.getName());

    private record Entry<T extends AppEvent>(Class<T> type, Consumer<? super T> handler) {
        void deliver(AppEvent event) {
            if (type.isInstance(event)) {
                handler.accept(type.cast(event));
            }
        }
    }

    private final CopyOnWriteArrayList<Entry<?>> entries = new CopyOnWriteArrayList<>();
    private final ExecutorService dispatcher = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "terrascope-events");
        thread.setDaemon(true);
        return thread;
    });

    /** Subscribes to {@code type} and its subtypes; {@code AppEvent.class} receives everything. */
    public <T extends AppEvent> Subscription subscribe(Class<T> type, Consumer<? super T> handler) {
        Entry<T> entry = new Entry<>(Objects.requireNonNull(type), Objects.requireNonNull(handler));
        entries.add(entry);
        return () -> entries.remove(entry);
    }

    public void publish(AppEvent event) {
        Objects.requireNonNull(event);
        try {
            dispatcher.execute(() -> deliver(event));
        } catch (RejectedExecutionException closed) {
            // The app is shutting down; late events are dropped on purpose.
        }
    }

    /**
     * Waits until every event published before this call has been delivered, or the timeout
     * elapsed. Must not be called from a handler.
     *
     * @return false on timeout, on interruption, or when the bus is already closed
     */
    public boolean drain(Duration timeout) {
        try {
            dispatcher.submit(() -> { }).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | RejectedExecutionException e) {
            return false;
        }
    }

    private void deliver(AppEvent event) {
        for (Entry<?> entry : entries) {
            try {
                entry.deliver(event);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Event handler failed for " + event.getClass().getSimpleName(), e);
            }
        }
    }

    /** Delivers what is queued (waiting at most two seconds), then stops. */
    @Override
    public void close() {
        drain(Duration.ofSeconds(2));
        dispatcher.shutdown();
        entries.clear();
    }
}
