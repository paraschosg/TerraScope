package com.terrascope.scan.builtin;

import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.TransportProtocol;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;

/**
 * Scans TCP ports by connecting to them, one virtual thread per connection.
 *
 * <p>Every host has a feeder that walks its ports in ascending order. Before a connection is
 * attempted the feeder waits for its turn at the pace of the host and of the whole scan, and for
 * a free slot of the host and of the whole scan, in this order; so neither one device nor the
 * network ever sees more than the {@link ScanPace} allows, and a slow device holds up nobody but
 * itself. A port that stayed silent is tried again as often as the pace says; a port that
 * answered is never tried twice.
 *
 * <p>Connections that were accepted are closed with a reset, which leaves no entry in this
 * computer's connection table; a scan of thousands of open ports would otherwise run out of
 * local ports.
 */
final class ConnectScanner {

    /** Receives every decision, on the thread of the connection. */
    @FunctionalInterface
    interface Sink {

        void decided(HostRecord host, PortResult result);
    }

    private static final Duration LOCAL_PROBLEM_PAUSE = Duration.ofMillis(200);

    private final ScanPace pace;
    private final boolean lateRefusals;

    /** @param lateRefusals true on Windows; see {@link ConnectOutcome} */
    ConnectScanner(ScanPace pace, boolean lateRefusals) {
        this.pace = pace;
        this.lateRefusals = lateRefusals;
    }

    /**
     * Scans {@code ports} on every host and returns when every port is decided.
     *
     * @param threads runs the feeders and the connections; shutting it down ends the scan
     * @throws InterruptedException when the calling thread is interrupted; ports that were not
     *                              decided by then are not reported
     */
    void scan(List<HostRecord> hosts, int[] ports, ExecutorService threads, Sink sink) throws InterruptedException {
        Semaphore slots = new Semaphore(pace.maxConnections(), true);
        RateLimiter overallPace = new RateLimiter(pace.connectionsPerSecond());
        List<Future<?>> feeders = new ArrayList<>();
        try {
            for (HostRecord host : hosts) {
                feeders.add(threads.submit(() -> {
                    feed(host, ports, threads, slots, overallPace, sink);
                    return null;
                }));
            }
        } catch (RejectedExecutionException stopped) {
            throw new InterruptedException("The scan was stopped");
        }
        for (Future<?> feeder : feeders) {
            try {
                feeder.get();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof InterruptedException) {
                    throw new InterruptedException("The scan was stopped");
                }
                throw new IllegalStateException("The port scan of a host failed", e.getCause());
            }
        }
    }

    private void feed(HostRecord host, int[] ports, ExecutorService threads, Semaphore slots,
                      RateLimiter overallPace, Sink sink) throws InterruptedException {
        Semaphore hostSlots = new Semaphore(pace.maxConnectionsPerHost());
        RateLimiter hostPace = new RateLimiter(pace.connectionsPerSecondPerHost());
        for (int port : ports) {
            hostPace.acquire();
            overallPace.acquire();
            hostSlots.acquire();
            slots.acquire();
            try {
                threads.execute(() -> {
                    try {
                        decide(host, port, hostPace, overallPace, sink);
                    } finally {
                        slots.release();
                        hostSlots.release();
                    }
                });
            } catch (RejectedExecutionException stopped) {
                slots.release();
                hostSlots.release();
                throw new InterruptedException("The scan was stopped");
            }
        }
        hostSlots.acquire(pace.maxConnectionsPerHost());
    }

    private void decide(HostRecord host, int port, RateLimiter hostPace, RateLimiter overallPace, Sink sink) {
        ConnectOutcome outcome = null;
        long micros = -1;
        try {
            for (int attempt = 0; attempt <= pace.retries(); attempt++) {
                if (attempt > 0) {
                    if (outcome.localProblem()) {
                        Thread.sleep(LOCAL_PROBLEM_PAUSE.multipliedBy(attempt));
                    }
                    hostPace.acquire();
                    overallPace.acquire();
                }
                long started = System.nanoTime();
                outcome = connect(host.inetAddress(), port);
                micros = (System.nanoTime() - started) / 1_000;
                if (!outcome.worthRetrying()) {
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (!outcome.cancelled() && !Thread.currentThread().isInterrupted()) {
            sink.decided(host, new PortResult(port, TransportProtocol.TCP, outcome.state(), outcome.reason(), micros,
                    null));
        }
    }

    private ConnectOutcome connect(InetAddress address, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), pace.connectTimeoutMillis());
            if (socket.getLocalPort() == port && socket.getLocalAddress().equals(address)) {
                return ConnectOutcome.SELF_CONNECT;
            }
            closeWithReset(socket);
            return ConnectOutcome.OPEN;
        } catch (IOException e) {
            return Thread.currentThread().isInterrupted()
                    ? ConnectOutcome.CANCELLED
                    : ConnectOutcome.of(e, pace.connectTimeoutMillis(), lateRefusals);
        }
    }

    private static void closeWithReset(Socket socket) {
        try {
            socket.setSoLinger(true, 0);
            socket.close();
        } catch (IOException e) {
            // The connection was accepted, which is all the scan wanted to know.
        }
    }
}
