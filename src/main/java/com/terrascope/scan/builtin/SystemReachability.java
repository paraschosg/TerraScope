package com.terrascope.scan.builtin;

import com.terrascope.model.scan.PortState;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Asks over the network. On Windows {@link InetAddress#isReachable} sends a real ICMP echo
 * request without administrator rights.
 */
public final class SystemReachability implements Reachability {

    private static final long ANSWER_GRACE_MILLIS = 250;

    @Override
    public Optional<Answer> echo(InetAddress address, int timeoutMillis) {
        long started = System.nanoTime();
        try {
            return address.isReachable(timeoutMillis)
                    ? Optional.of(new Answer("echo-reply", microsSince(started)))
                    : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Answer> tcpPing(InetAddress address, int[] ports, int timeoutMillis)
            throws InterruptedException {
        long started = System.nanoTime();
        ExecutorService attempts = Executors.newVirtualThreadPerTaskExecutor();
        try {
            ExecutorCompletionService<Optional<String>> finished = new ExecutorCompletionService<>(attempts);
            for (int port : ports) {
                finished.submit(() -> attempt(address, port, timeoutMillis));
            }
            for (int i = 0; i < ports.length; i++) {
                Future<Optional<String>> next = finished.poll(timeoutMillis + ANSWER_GRACE_MILLIS, TimeUnit.MILLISECONDS);
                if (next == null) {
                    break;
                }
                Optional<String> reason = resultOf(next);
                if (reason.isPresent()) {
                    return Optional.of(new Answer(reason.get(), microsSince(started)));
                }
            }
            return Optional.empty();
        } finally {
            attempts.shutdownNow();
        }
    }

    private static Optional<String> resultOf(Future<Optional<String>> attempt) throws InterruptedException {
        try {
            return attempt.get();
        } catch (ExecutionException e) {
            return Optional.empty();
        }
    }

    private static Optional<String> attempt(InetAddress address, int port, int timeoutMillis) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), timeoutMillis);
            socket.setSoLinger(true, 0);
            return Optional.of("tcp-response:" + port);
        } catch (IOException e) {
            boolean refused = ConnectOutcome.of(e, timeoutMillis, false).state() == PortState.CLOSED;
            return refused ? Optional.of("tcp-response:" + port) : Optional.empty();
        }
    }

    private static long microsSince(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000;
    }
}
