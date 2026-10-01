package com.terrascope.scan.builtin;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.LoopbackServices;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.BindException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static com.terrascope.scan.LoopbackServices.LOOPBACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pieces of the built-in engine: pacing, outcome mapping, the host record and the reachability checks. */
class EnginePartsTest {

    @Test
    void rateLimiterSpreadsPermitsEvenlyWithoutBursts() throws Exception {
        AtomicLong now = new AtomicLong();
        List<Long> passed = new ArrayList<>();
        RateLimiter limiter = new RateLimiter(50, now::get, nanos -> now.addAndGet(nanos));
        for (int i = 0; i < 100; i++) {
            limiter.acquire();
            passed.add(now.get());
        }
        double seconds = (passed.getLast() - passed.getFirst()) / 1e9;
        assertEquals(99 / 50.0, seconds, 0.05, "100 permits at 50 per second take about two seconds");
        now.addAndGet(Duration.ofSeconds(10).toNanos());
        long before = now.get();
        limiter.acquire();
        limiter.acquire();
        assertTrue(now.get() - before >= 15_000_000L, "a pause is not followed by a burst");
    }

    @Test
    void rateLimiterWithoutLimitNeverWaits() throws Exception {
        RateLimiter limiter = new RateLimiter(0, () -> 0, nanos -> {
            throw new AssertionError("waited");
        });
        for (int i = 0; i < 1_000; i++) {
            limiter.acquire();
        }
    }

    @Test
    void paceTableIsGentlestWhenPolite() {
        ScanPace polite = ScanPace.of(ScanTiming.POLITE);
        ScanPace normal = ScanPace.of(ScanTiming.NORMAL);
        ScanPace fast = ScanPace.of(ScanTiming.FAST);
        assertEquals(6, polite.maxConnectionsPerHost());
        assertEquals(50, polite.connectionsPerSecondPerHost());
        assertEquals(150, polite.connectionsPerSecond());
        assertTrue(polite.connectTimeoutMillis() >= ConnectOutcome.REFUSAL_VISIBLE_AFTER_MILLIS);
        assertTrue(polite.maxConnections() < normal.maxConnections() && normal.maxConnections() < fast.maxConnections());
        assertTrue(polite.serviceProbesPerHost() <= normal.serviceProbesPerHost());
        assertEquals(0, fast.retries());
        assertEquals(1, ScanPace.assumedAnswering(1, true));
        assertEquals(32, ScanPace.assumedAnswering(254, true));
        assertEquals(254, ScanPace.assumedAnswering(254, false));
    }

    @Test
    void connectOutcomes() {
        assertEquals(ConnectOutcome.REFUSED, ConnectOutcome.of(new ConnectException("Connection refused: connect"),
                1000, true));
        ConnectOutcome lateWindows = ConnectOutcome.of(new SocketTimeoutException("Connect timed out"), 1000, true);
        assertEquals(PortState.CLOSED_FILTERED, lateWindows.state());
        assertEquals("no-response", lateWindows.reason());
        assertTrue(lateWindows.worthRetrying());
        assertEquals(PortState.FILTERED, ConnectOutcome.of(new SocketTimeoutException("x"), 2500, true).state());
        assertEquals(PortState.FILTERED, ConnectOutcome.of(new SocketTimeoutException("x"), 800, false).state());
        assertEquals("host-unreach", ConnectOutcome.of(new NoRouteToHostException("x"), 1000, true).reason());
        ConnectOutcome noPorts = ConnectOutcome.of(new BindException("Address already in use"), 1000, true);
        assertEquals(PortState.UNKNOWN, noPorts.state());
        assertTrue(noPorts.localProblem());
        ConnectOutcome denied = ConnectOutcome.of(new SocketException("Permission denied: connect"), 1000, true);
        assertEquals(PortState.UNKNOWN, denied.state());
        assertEquals("local-error:permission-denied", denied.reason());
        assertTrue(ConnectOutcome.of(new SocketException("Socket closed"), 1000, true).cancelled());
        assertEquals(PortState.UNKNOWN, ConnectOutcome.of(new IOException("odd"), 1000, true).state());
    }

    @Test
    void hostRecordListsOpenPortsAndGroupsTheRest() {
        HostRecord record = new HostRecord(LOOPBACK, false, List.of("box.lan"));
        record.foundUp("echo-reply", 500, false);
        record.port(new PortResult(22, TransportProtocol.TCP, PortState.OPEN, "syn-ack", 10, null));
        for (int port = 1000; port < 1100; port++) {
            record.port(new PortResult(port, TransportProtocol.TCP, PortState.CLOSED, "conn-refused", 10, null));
        }
        for (int port = 2000; port < 2003; port++) {
            record.port(new PortResult(port, TransportProtocol.TCP, PortState.FILTERED, "no-response", 10, null));
        }
        record.port(new PortResult(3000, TransportProtocol.TCP, PortState.UNKNOWN, "local-error:BindException", 1, null));
        record.foundUp("neighbor-table", -1, true);
        record.foundUp("tcp-response:80", 900, false);
        Host host = record.snapshot(Instant.EPOCH);
        assertEquals(Host.Status.UP, host.status());
        assertEquals("neighbor-table", host.statusReason(), "only more trusted evidence replaces earlier");
        assertEquals(500, host.rttMicros());
        assertEquals(List.of("box.lan"), host.hostnames());
        assertEquals(List.of(22, 2000, 2001, 2002, 3000), host.ports().stream().map(PortResult::port).toList());
        assertEquals(List.of(new PortGroup(TransportProtocol.TCP, PortState.CLOSED, 100, "conn-refused")),
                host.otherPorts());
        assertEquals(105, host.probedPortCount());
        assertTrue(record.takeChanged());
        assertFalse(record.takeChanged());
        assertEquals(22, record.firstAnsweringPort().port());
    }

    @Test
    void reachabilityOnLoopback() throws Exception {
        SystemReachability reachability = new SystemReachability();
        Optional<Reachability.Answer> echo = reachability.echo(LOOPBACK, 1_000);
        assertTrue(echo.isPresent());
        assertEquals("echo-reply", echo.get().reason());
        int closed = LoopbackServices.closedPort();
        Optional<Reachability.Answer> refused = reachability.tcpPing(LOOPBACK, new int[] {closed}, 1_000);
        assertEquals(Optional.of("tcp-response:" + closed), refused.map(Reachability.Answer::reason),
                "a refusal proves the host as well as an accepted connection");
        try (LoopbackServices services = new LoopbackServices()) {
            int open = services.closing();
            assertEquals(Optional.of("tcp-response:" + open),
                    reachability.tcpPing(LOOPBACK, new int[] {open}, 1_000).map(Reachability.Answer::reason));
        }
    }
}
