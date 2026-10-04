package com.terrascope.ui.dashboard;

import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.DailyActivity;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.ProtocolShare;
import com.terrascope.model.insights.Totals;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.topology.TopoLink;
import com.terrascope.model.topology.TopoNode;
import com.terrascope.model.topology.TopologyGraph;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.shell.NavRequest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What the dashboard says, as pure functions of the service data: the stat strip with its deltas
 * in words, the protocol bars, the first-run decision, where an activity entry leads and the
 * network map card's graph. Thread-safe.
 */
final class DashboardModel {

    /** At most six series plus "Other" (DESIGN §B5). */
    static final int MAX_SERIES = 6;

    /** The measure of the protocol chart. */
    enum Measure {
        PACKETS("Packets"), BYTES("Bytes");

        private final String label;

        Measure(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    /** One tile of the stat strip. */
    record Stat(String label, String value, String delta) {
    }

    /**
     * One bar of the protocol chart.
     *
     * @param share    of the total, 0..1, for the percentage
     * @param relative of the largest bar, 0..1, for the bar length
     */
    record Bar(ProtocolFamily family, long value, double share, double relative) {
    }

    private DashboardModel() {
    }

    // Stat strip ---------------------------------------------------------------------------------

    /** SCANS RUN, DEVICES FOUND, OPEN PORTS, PACKETS with their deltas in words (DESIGN §F2). */
    static List<Stat> stats(Totals totals, List<DailyActivity> activity, Period period) {
        return List.of(
                new Stat("Scans run", Formats.count(totals.scans()), scansDelta(activity, period)),
                new Stat("Devices found", Formats.count(totals.devices()), newDevicesDelta(totals.newDevices(), period)),
                new Stat("Open ports", Formats.count(totals.openPorts()),
                        totals.newlyOpenPorts() == 0 ? "None newly open"
                                : Formats.count(totals.newlyOpenPorts()) + " newly open"),
                new Stat("Packets", Formats.compact(totals.packets()),
                        totals.captureSessions() == 0 ? "No captures"
                                : Formats.plural(totals.captureSessions(), "capture", "captures")));
    }

    /**
     * Devices first seen in the period, saying which period ("12 new in 30 days", "3 new this
     * week", "31 new since the first scan"), so it never reads as the map card's "new this week".
     */
    static String newDevicesDelta(long fresh, Period period) {
        String when = switch (period) {
            case LAST_7_DAYS -> "this week";
            case LAST_30_DAYS -> "in 30 days";
            case ALL_TIME -> "since the first scan";
        };
        return (fresh == 0 ? "None" : Formats.count(fresh)) + " new " + when;
    }

    /** "+6 this week" (or "today" for the 7-day period); "None this week" when there were none. */
    static String scansDelta(List<DailyActivity> activity, Period period) {
        boolean week = period != Period.LAST_7_DAYS;
        int days = week ? 7 : 1;
        long recent = 0;
        for (int i = Math.max(0, activity.size() - days); i < activity.size(); i++) {
            recent += activity.get(i).scans();
        }
        String when = week ? "this week" : "today";
        return recent == 0 ? "None " + when : "+" + Formats.count(recent) + " " + when;
    }

    /** Label of a period on the segmented control. */
    static String periodLabel(Period period) {
        return switch (period) {
            case LAST_7_DAYS -> "7 days";
            case LAST_30_DAYS -> "30 days";
            case ALL_TIME -> "All time";
        };
    }

    /** Nothing at all is recorded: no scan, no capture, no device. */
    static boolean nothingRecorded(Totals totals) {
        return totals.scans() == 0 && totals.captureSessions() == 0 && totals.devices() == 0;
    }

    // Protocol chart ----------------------------------------------------------------------------

    /**
     * The largest families first, at most {@link #MAX_SERIES}, then everything else (and the
     * OTHER family itself) summed into one "Other" bar. Empty when there is no traffic.
     */
    static List<Bar> protocolBars(List<ProtocolShare> mix, Measure measure) {
        Map<ProtocolFamily, Long> byFamily = new LinkedHashMap<>();
        long total = 0;
        for (ProtocolShare share : mix) {
            long value = measure == Measure.PACKETS ? share.packets() : share.bytes();
            if (value > 0) {
                byFamily.merge(share.family(), value, Long::sum);
                total += value;
            }
        }
        if (total == 0) {
            return List.of();
        }
        long other = byFamily.getOrDefault(ProtocolFamily.OTHER, 0L);
        List<Map.Entry<ProtocolFamily, Long>> named = byFamily.entrySet().stream()
                .filter(e -> e.getKey() != ProtocolFamily.OTHER)
                .sorted(Map.Entry.<ProtocolFamily, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .toList();
        List<Map.Entry<ProtocolFamily, Long>> shown = named.subList(0, Math.min(MAX_SERIES, named.size()));
        for (int i = shown.size(); i < named.size(); i++) {
            other += named.get(i).getValue();
        }
        long largest = Math.max(other, shown.isEmpty() ? 0 : shown.getFirst().getValue());
        List<Bar> bars = new ArrayList<>();
        for (Map.Entry<ProtocolFamily, Long> entry : shown) {
            bars.add(bar(entry.getKey(), entry.getValue(), total, largest));
        }
        if (other > 0) {
            bars.add(bar(ProtocolFamily.OTHER, other, total, largest));
        }
        return List.copyOf(bars);
    }

    private static Bar bar(ProtocolFamily family, long value, long total, long largest) {
        return new Bar(family, value, (double) value / total, largest == 0 ? 0 : (double) value / largest);
    }

    /** The value beside a bar: "12 482" packets or "12.5 MB". */
    static String barValue(Bar bar, Measure measure) {
        return measure == Measure.PACKETS ? Formats.compact(bar.value()) : Formats.bytes(bar.value());
    }

    // Navigation --------------------------------------------------------------------------------

    /** Where an activity entry leads in History, if anywhere. */
    static Optional<NavRequest> target(ActivityEntry entry) {
        if (entry.referenceId() == null || entry.referenceId() <= 0) {
            return Optional.empty();
        }
        return switch (entry.kind()) {
            case SCAN -> Optional.of(new NavRequest.ShowScan(entry.referenceId()));
            case CAPTURE -> Optional.of(new NavRequest.ShowCapture(entry.referenceId()));
            default -> Optional.empty();
        };
    }

    /** The second line of an activity entry: its kind, then its detail; the kind only when it adds something. */
    static String activityDetail(ActivityEntry entry) {
        String kind = entry.kind().label();
        if (entry.detail().isBlank()) {
            return entry.title().equalsIgnoreCase(kind) ? "" : kind;
        }
        return kind + " · " + entry.detail();
    }

    /** The chip of a finding: shape and word; colour third. */
    static Chip.Variant chipOf(Severity severity) {
        return switch (severity) {
            case HIGH -> Chip.Variant.DANGER;
            case MEDIUM -> Chip.Variant.WARNING;
            case LOW -> Chip.Variant.INFO;
            case INFO -> Chip.Variant.NEUTRAL;
        };
    }

    // Map card ----------------------------------------------------------------------------------

    /**
     * "31 known devices, 3 new this week"; "No devices yet". The map shows every device the account
     * knows, whatever the period, and marks as new those first seen in the last seven days and not
     * marked as known ({@link Device#recent()}); the caption says exactly that.
     */
    /** " · 12 Wi-Fi networks nearby" after the map caption, or empty when no survey was recorded in the period. */
    static String wifiSuffix(com.terrascope.model.insights.Totals totals) {
        if (totals.wifiSurveys() == 0 || totals.wifiNetworks() == 0) {
            return "";
        }
        return " · " + Formats.plural(totals.wifiNetworks(), "Wi-Fi network", "Wi-Fi networks") + " nearby";
    }

    static String mapCaption(List<Device> devices) {
        if (devices.isEmpty()) {
            return "No devices yet";
        }
        long fresh = devices.stream().filter(Device::recent).count();
        return Formats.count(devices.size()) + (devices.size() == 1 ? " known device" : " known devices")
                + (fresh == 0 ? "" : ", " + Formats.count(fresh) + " new this week");
    }

    /**
     * The known devices as a map: the gateway in the centre (the device a scan saw as gateway, or
     * the default gateway of this computer), this computer, and every other device linked to the
     * gateway. Node ids are addresses.
     */
    static TopologyGraph mapGraph(List<Device> devices, NetworkContext network) {
        String gatewayAddress = network == null ? null : network.defaultGateway();
        Set<String> local = new HashSet<>();
        if (network != null) {
            for (LocalInterface adapter : network.interfaces()) {
                if (adapter.ipv4() != null && adapter.up() && !adapter.loopback()) {
                    local.add(adapter.ipv4());
                }
            }
        }
        List<Device> sorted = devices.stream()
                .sorted(Comparator.comparing(Device::address))
                .toList();
        int maxPorts = sorted.stream().mapToInt(d -> d.openPorts().size()).max().orElse(0);
        Map<String, TopoNode> nodes = new LinkedHashMap<>();
        String gatewayId = null;
        for (Device device : sorted) {
            if (gatewayId == null && (device.gateway() || device.address().equals(gatewayAddress))) {
                gatewayId = device.address();
            }
        }
        boolean thisComputer = false;
        for (Device device : sorted) {
            if (nodes.containsKey(device.address())) {
                continue;
            }
            NodeRole role = device.address().equals(gatewayId) ? NodeRole.GATEWAY
                    : local.contains(device.address()) ? NodeRole.THIS_COMPUTER : NodeRole.HOST;
            thisComputer |= role == NodeRole.THIS_COMPUTER;
            NodeStatus status = device.recent() ? NodeStatus.NEW : device.online() ? NodeStatus.ONLINE : NodeStatus.OFFLINE;
            double weight = maxPorts == 0 ? 0 : (double) device.openPorts().size() / maxPorts;
            nodes.put(device.address(), new TopoNode(device.address(),
                    role == NodeRole.GATEWAY && device.displayName().equals(device.address()) ? "Gateway" : device.displayName(),
                    device.address(), role, status, weight, ""));
        }
        if (gatewayId == null && gatewayAddress != null && !gatewayAddress.isBlank()) {
            gatewayId = gatewayAddress;
            nodes.put(gatewayAddress, new TopoNode(gatewayAddress, "Gateway", gatewayAddress, NodeRole.GATEWAY,
                    NodeStatus.UNKNOWN, 0, ""));
        }
        if (!thisComputer && !local.isEmpty() && !nodes.isEmpty()) {
            String address = local.stream().sorted().findFirst().orElseThrow();
            if (!nodes.containsKey(address)) {
                nodes.put(address, new TopoNode(address, "This computer", address, NodeRole.THIS_COMPUTER,
                        NodeStatus.ONLINE, 0, ""));
            }
        }
        List<TopoLink> links = new ArrayList<>();
        if (gatewayId != null) {
            for (TopoNode node : nodes.values()) {
                if (!node.id().equals(gatewayId)) {
                    links.add(new TopoLink(node.id(), gatewayId));
                }
            }
        }
        return new TopologyGraph(List.copyOf(nodes.values()), links);
    }
}
