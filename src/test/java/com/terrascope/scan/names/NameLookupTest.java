package com.terrascope.scan.names;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Forward and reverse lookups with resolvers that answer, refuse or hang, all in memory. */
class NameLookupTest {

    private static final InetAddress ADDRESS = InetAddress.ofLiteral("192.168.1.20");

    @Test
    void forwardLookupsRunTogetherWithinOneBudget() {
        CountDownLatch never = new CountDownLatch(1);
        AtomicInteger asked = new AtomicInteger();
        try (HostNameLookup lookup = new HostNameLookup(name -> {
            asked.incrementAndGet();
            return switch (name) {
                case "known" -> List.of(ADDRESS);
                case "hangs" -> {
                    try {
                        never.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    yield List.of(ADDRESS);
                }
                default -> throw new UnknownHostException(name);
            };
        }, Duration.ofMillis(300), System::nanoTime)) {
            long started = System.nanoTime();
            Map<String, HostNameLookup.Answer> answers = lookup.resolveAll(List.of("known", "hangs", "unknown", "known"));
            long millis = (System.nanoTime() - started) / 1_000_000;
            assertTrue(millis < 1_000, millis + " ms for all names together");
            assertEquals(List.of("known", "hangs", "unknown"), List.copyOf(answers.keySet()));
            assertEquals(HostNameLookup.Status.RESOLVED, answers.get("known").status());
            assertEquals(List.of(ADDRESS), answers.get("known").addresses());
            assertEquals(HostNameLookup.Status.TIMED_OUT, answers.get("hangs").status());
            assertEquals(HostNameLookup.Status.UNKNOWN, answers.get("unknown").status());
            lookup.resolveAll(List.of("known", "unknown"));
            assertEquals(3, asked.get(), "answers are remembered, missing ones too");
            never.countDown();
        }
    }

    @Test
    void reverseLookupsWalkAwayFromAHangingResolverAndStayAvailable() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (ReverseDns names = new ReverseDns(2, address -> {
            if (address.getHostAddress().endsWith(".20")) {
                return "printer.lan";
            }
            if (address.getHostAddress().endsWith(".21")) {
                return null;
            }
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "late.lan";
        }, Duration.ofMinutes(10), System::nanoTime)) {
            assertEquals(new ReverseDns.Answer(ReverseDns.Status.RESOLVED, "printer.lan"),
                    names.resolve(ADDRESS, Duration.ofSeconds(1)));
            assertEquals(ReverseDns.Status.NO_NAME,
                    names.resolve(InetAddress.ofLiteral("192.168.1.21"), Duration.ofSeconds(1)).status());
            long started = System.nanoTime();
            assertEquals(ReverseDns.Status.TIMED_OUT,
                    names.resolve(InetAddress.ofLiteral("192.168.1.30"), Duration.ofMillis(200)).status());
            assertEquals(ReverseDns.Status.TIMED_OUT,
                    names.resolve(InetAddress.ofLiteral("192.168.1.31"), Duration.ofMillis(200)).status());
            assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000);
            assertEquals(0, names.freeWorkers(), "both workers are stuck");
            started = System.nanoTime();
            assertEquals(ReverseDns.Status.BUSY,
                    names.resolve(InetAddress.ofLiteral("192.168.1.32"), Duration.ofSeconds(1)).status());
            assertTrue((System.nanoTime() - started) / 1_000_000 < 100, "turned away at once");
            assertEquals("printer.lan", names.resolve(ADDRESS, Duration.ofSeconds(1)).name(), "remembered");
            release.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (names.freeWorkers() < 2 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(2, names.freeWorkers(), "abandoned lookups give their workers back when they end");
        }
    }
}
