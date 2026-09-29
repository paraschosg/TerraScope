package com.terrascope.scan.names;

import com.terrascope.core.Threads;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/**
 * Finds the addresses of host names within one time budget per call. Thread-safe.
 *
 * <p>The system resolver cannot be interrupted, so lookups run on daemon platform threads and
 * the caller walks away when the budget is used up. A lookup that was walked away from still
 * finishes in the background and its answer is remembered, so that asking again shortly after
 * succeeds at once. Answers are reused for {@link #ANSWER_MEMORY}: a scan that starts right after
 * its plan was shown scans the addresses the plan was made for.
 */
public final class HostNameLookup implements AutoCloseable {

    public static final Duration BUDGET = Duration.ofSeconds(2);
    public static final Duration ANSWER_MEMORY = Duration.ofMinutes(5);

    private static final Duration UNKNOWN_MEMORY = Duration.ofSeconds(30);
    private static final int WORKERS = 8;

    /** Asks the name service. May block for as long as the operating system likes. */
    @FunctionalInterface
    public interface Resolver {

        List<InetAddress> addressesOf(String hostName) throws UnknownHostException;
    }

    /** How a lookup ended. */
    public enum Status {
        RESOLVED,
        /** The name service answered that the name does not exist. */
        UNKNOWN,
        /** No answer within the budget. */
        TIMED_OUT
    }

    /** @param addresses the addresses in the order the resolver gave them; empty unless RESOLVED */
    public record Answer(Status status, List<InetAddress> addresses) {

        public Answer {
            addresses = List.copyOf(addresses);
        }
    }

    private record Remembered(Answer answer, long expiresAtNanos) {
    }

    private final Resolver resolver;
    private final Duration budget;
    private final LongSupplier nanoClock;
    private final ExecutorService workers = Executors.newFixedThreadPool(WORKERS, Threads.daemon("terrascope-dns-"));
    private final ConcurrentHashMap<String, Remembered> remembered = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<Answer>> running = new ConcurrentHashMap<>();

    /** Uses the system resolver and the two-second budget of the scan service's contract. */
    public static HostNameLookup ofSystem() {
        return new HostNameLookup(name -> List.of(InetAddress.getAllByName(name)), BUDGET, System::nanoTime);
    }

    /** @param nanoClock monotonic time in nanoseconds */
    public HostNameLookup(Resolver resolver, Duration budget, LongSupplier nanoClock) {
        this.resolver = resolver;
        this.budget = budget;
        this.nanoClock = nanoClock;
    }

    /**
     * Looks all names up at the same time and returns when every answer is there or the budget is
     * used up, whichever comes first. Does not block when every name has a remembered answer.
     *
     * @return one answer per distinct name, in the order given
     */
    public Map<String, Answer> resolveAll(Collection<String> hostNames) {
        long deadline = nanoClock.getAsLong() + budget.toNanos();
        Map<String, CompletableFuture<Answer>> lookups = new LinkedHashMap<>();
        for (String name : new LinkedHashSet<>(hostNames)) {
            lookups.put(name, lookUp(name));
        }
        Map<String, Answer> answers = new LinkedHashMap<>();
        lookups.forEach((name, lookup) -> answers.put(name, await(lookup, deadline)));
        return answers;
    }

    private CompletableFuture<Answer> lookUp(String name) {
        Remembered known = remembered.get(name);
        if (known != null && known.expiresAtNanos() - nanoClock.getAsLong() > 0) {
            return CompletableFuture.completedFuture(known.answer());
        }
        return running.computeIfAbsent(name, this::start);
    }

    private CompletableFuture<Answer> start(String name) {
        CompletableFuture<Answer> lookup = new CompletableFuture<>();
        try {
            workers.execute(() -> {
                Answer answer = ask(name);
                Duration memory = answer.status() == Status.RESOLVED ? ANSWER_MEMORY : UNKNOWN_MEMORY;
                remembered.put(name, new Remembered(answer, nanoClock.getAsLong() + memory.toNanos()));
                running.remove(name);
                lookup.complete(answer);
            });
        } catch (RejectedExecutionException closed) {
            lookup.complete(new Answer(Status.TIMED_OUT, List.of()));
        }
        return lookup;
    }

    private Answer ask(String name) {
        try {
            List<InetAddress> addresses = resolver.addressesOf(name);
            return addresses.isEmpty()
                    ? new Answer(Status.UNKNOWN, List.of())
                    : new Answer(Status.RESOLVED, addresses);
        } catch (UnknownHostException | RuntimeException e) {
            return new Answer(Status.UNKNOWN, List.of());
        }
    }

    private Answer await(CompletableFuture<Answer> lookup, long deadline) {
        long remaining = Math.max(0, deadline - nanoClock.getAsLong());
        try {
            return lookup.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException e) {
            return new Answer(Status.TIMED_OUT, List.of());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Answer(Status.TIMED_OUT, List.of());
        }
    }

    /** Stops the workers. Abandoned lookups end when the operating system gives up on them. */
    @Override
    public void close() {
        workers.shutdownNow();
    }
}
