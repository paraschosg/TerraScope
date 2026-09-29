package com.terrascope.scan.names;

import com.terrascope.core.Threads;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Finds the name of an address with a hard time limit. Thread-safe.
 *
 * <p>The system resolver cannot be interrupted and may block for many seconds per address when
 * the DNS server does not answer. Lookups therefore run on a few daemon platform threads (a stuck
 * native call on a virtual thread would hold its carrier), the caller walks away when the limit
 * is reached, and once every worker is stuck new requests are turned away at once instead of
 * queueing behind them. Answers are remembered, the missing ones too.
 */
public final class ReverseDns implements AutoCloseable {

    /** How a lookup ended. */
    public enum Status {
        /** The address has a name. */
        RESOLVED,
        /** The resolver answered that there is no name. */
        NO_NAME,
        /** No answer within the limit; the lookup was abandoned. */
        TIMED_OUT,
        /** Every worker is occupied, most likely by abandoned lookups. */
        BUSY,
        /** The lookup failed or was interrupted. */
        FAILED
    }

    /** @param name the name when {@code status} is RESOLVED, else null */
    public record Answer(Status status, String name) {
    }

    private static final Duration UNANSWERED_MEMORY = Duration.ofMinutes(1);

    private record Remembered(Answer answer, long expiresAtNanos) {
    }

    private final ExecutorService workers;
    private final Semaphore freeWorkers;
    private final Function<InetAddress, String> resolver;
    private final long memoryNanos;
    private final LongSupplier nanoClock;
    private final ConcurrentHashMap<String, Remembered> remembered = new ConcurrentHashMap<>();

    /** Looks names up with the system resolver and remembers answers for ten minutes. */
    public static ReverseDns ofSystem(int workers) {
        return new ReverseDns(workers, ReverseDns::systemName, Duration.ofMinutes(10), System::nanoTime);
    }

    /**
     * @param resolver  returns the name of an address, or null when it has none; may block
     * @param memory    how long an answer is reused
     * @param nanoClock monotonic time in nanoseconds
     */
    public ReverseDns(int workers, Function<InetAddress, String> resolver, Duration memory, LongSupplier nanoClock) {
        this.workers = Executors.newFixedThreadPool(workers, Threads.daemon("terrascope-rdns-"));
        this.freeWorkers = new Semaphore(workers);
        this.resolver = resolver;
        this.memoryNanos = memory.toNanos();
        this.nanoClock = nanoClock;
    }

    private static String systemName(InetAddress address) {
        try {
            InetAddress bare = InetAddress.getByAddress(address.getAddress());
            String name = bare.getCanonicalHostName();
            return name == null || name.equals(bare.getHostAddress()) ? null : name;
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** Returns after at most {@code limit}, whatever the resolver does. */
    public Answer resolve(InetAddress address, Duration limit) {
        String key = address.getHostAddress();
        Remembered known = remembered.get(key);
        if (known != null && known.expiresAtNanos() - nanoClock.getAsLong() > 0) {
            return known.answer();
        }
        if (!freeWorkers.tryAcquire()) {
            return new Answer(Status.BUSY, null);
        }
        Future<String> lookup;
        try {
            lookup = workers.submit(() -> {
                try {
                    return resolver.apply(address);
                } finally {
                    freeWorkers.release();
                }
            });
        } catch (RejectedExecutionException closed) {
            freeWorkers.release();
            return new Answer(Status.FAILED, null);
        }
        try {
            String name = lookup.get(limit.toMillis(), TimeUnit.MILLISECONDS);
            return remember(key, new Answer(name == null ? Status.NO_NAME : Status.RESOLVED, name), memoryNanos);
        } catch (TimeoutException e) {
            lookup.cancel(true);
            return remember(key, new Answer(Status.TIMED_OUT, null),
                    Math.min(memoryNanos, UNANSWERED_MEMORY.toNanos()));
        } catch (ExecutionException e) {
            return new Answer(Status.FAILED, null);
        } catch (InterruptedException e) {
            lookup.cancel(true);
            Thread.currentThread().interrupt();
            return new Answer(Status.FAILED, null);
        }
    }

    private Answer remember(String key, Answer answer, long forNanos) {
        remembered.put(key, new Remembered(answer, nanoClock.getAsLong() + forNanos));
        return answer;
    }

    /** Workers that are not occupied by a running or abandoned lookup. */
    public int freeWorkers() {
        return freeWorkers.availablePermits();
    }

    /** Stops the workers. Abandoned lookups end when the operating system gives up on them. */
    @Override
    public void close() {
        workers.shutdownNow();
    }
}
