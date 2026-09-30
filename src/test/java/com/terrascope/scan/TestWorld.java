package com.terrascope.scan;

import com.terrascope.core.EventBus;
import com.terrascope.model.net.Neighbor;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.scan.builtin.BuiltInEngine;
import com.terrascope.scan.builtin.Reachability;
import com.terrascope.scan.names.HostNameLookup;
import com.terrascope.scan.net.LocalNetworkReader;
import com.terrascope.scan.nmap.NmapEngine;
import com.terrascope.scan.nmap.NmapLocator;
import com.terrascope.scan.os.TtlReader;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The outside world of a scan module under test. By default nothing leaves this computer: nobody
 * answers pings, the neighbour table is empty, nmap is not installed, and only "localhost" has
 * an address. Tests replace what they need.
 */
final class TestWorld {

    static final LocalNetworkReader.Adapter LOOPBACK_ADAPTER = new LocalNetworkReader.Adapter(1, "loopback_0",
            "Software Loopback Interface 1", null, "127.0.0.1", 8, true, true, true);

    /** Sends nothing and hears nothing. */
    static final Reachability NOBODY_ANSWERS = new Reachability() {
        @Override
        public Optional<Answer> echo(InetAddress address, int timeoutMillis) {
            return Optional.empty();
        }

        @Override
        public Optional<Answer> tcpPing(InetAddress address, int[] ports, int timeoutMillis) {
            return Optional.empty();
        }
    };

    Supplier<LocalNetworkReader.Snapshot> configuration =
            () -> new LocalNetworkReader.Snapshot(List.of(LOOPBACK_ADAPTER), List.of(), List.of());
    Supplier<List<Neighbor>> neighbors = List::of;
    Reachability reachability = NOBODY_ANSWERS;
    TtlReader ttl = (address, timeout) -> OptionalInt.empty();
    NmapLocator nmapLocator = new NmapLocator(variable -> null, executable -> Optional.empty());
    NmapEngine.Launcher nmapLauncher = (command, parser, sink) -> {
        throw new IOException("no nmap in this test");
    };
    Function<ScanPlan, Duration> nmapLimit = NmapEngine.DEFAULT_LIMIT;
    final Map<String, List<InetAddress>> names = new HashMap<>(Map.of("localhost",
            List.of(InetAddress.ofLiteral("127.0.0.1"), InetAddress.ofLiteral("::1"))));
    HostNameLookup.Resolver resolver = name -> {
        List<InetAddress> found = names.get(name);
        if (found == null) {
            throw new UnknownHostException(name);
        }
        return found;
    };
    Function<InetAddress, String> reverseNames = address -> null;
    Clock clock = Clock.systemUTC();
    boolean lateRefusals = BuiltInEngine.onWindows();

    ScanModule.Environment environment() {
        return new ScanModule.Environment(configuration, neighbors, Map::of, reachability, ttl, nmapLocator,
                nmapLauncher, nmapLimit, resolver, reverseNames, clock, lateRefusals);
    }

    ScanModule module(EventBus events, TestAccounts accounts, TestSettings settings) {
        return ScanModule.create(events, accounts, settings, environment());
    }
}
