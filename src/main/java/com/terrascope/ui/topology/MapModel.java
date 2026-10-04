package com.terrascope.ui.topology;

import com.terrascope.model.inventory.Device;
import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.topology.TopoLink;
import com.terrascope.model.topology.TopoNode;
import com.terrascope.model.topology.TopologyGraph;
import com.terrascope.ui.history.DeviceStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The network map built from the device inventory and what this computer knows about its network
 * (DESIGN §F5, §G): the gateway in the centre, this computer beside it, every other device grouped
 * by its subnet; with more than one subnet each gets a hub. Status comes from online and recent,
 * weight from the open ports. Pure and immutable; build it off the JavaFX thread.
 */
final class MapModel {

    static final String YOU = "you";
    static final String GATEWAY = "gateway";
    static final String DEVICE_PREFIX = "device:";
    static final String GROUP_PREFIX = "group:";
    static final String AGGREGATE_PREFIX = "aggregate:";
    /** A device with this many open ports or more is drawn at full weight. */
    static final int FULL_WEIGHT_PORTS = 10;

    private final TopologyGraph graph;
    private final List<Device> devices;
    private final Map<String, String> idByAddress;
    private final Map<String, Device> deviceById;
    private final Map<String, String> groupById;
    private final Map<String, List<Device>> devicesByGroup;
    private final String youAddress;
    private final String youConnection;
    private final String gatewayAddress;

    private MapModel(TopologyGraph graph, List<Device> devices, Map<String, String> idByAddress,
                     Map<String, Device> deviceById, Map<String, String> groupById,
                     Map<String, List<Device>> devicesByGroup, String youAddress, String youConnection,
                     String gatewayAddress) {
        this.graph = graph;
        this.devices = List.copyOf(devices);
        this.idByAddress = Map.copyOf(idByAddress);
        this.deviceById = Map.copyOf(deviceById);
        this.groupById = Map.copyOf(groupById);
        Map<String, List<Device>> groups = new LinkedHashMap<>();
        devicesByGroup.forEach((group, list) -> groups.put(group, List.copyOf(list)));
        this.devicesByGroup = java.util.Collections.unmodifiableMap(groups);
        this.youAddress = youAddress;
        this.youConnection = youConnection;
        this.gatewayAddress = gatewayAddress;
    }

    static MapModel empty() {
        return new MapModel(TopologyGraph.empty(), List.of(), Map.of(), Map.of(), Map.of(), Map.of(), null, null, null);
    }

    /**
     * @param devices most recently seen first, as {@code InventoryService.devices("")} returns them
     */
    static MapModel build(List<Device> devices, NetworkContext context) {
        List<LocalInterface> interfaces = context == null ? List.of() : context.interfaces();
        LocalInterface you = thisComputer(interfaces);
        String youAddress = you == null ? null : you.ipv4();
        String gatewayAddress = context == null ? null : blankToNull(context.defaultGateway());
        if (gatewayAddress == null) {
            gatewayAddress = devices.stream().filter(Device::gateway).map(Device::address).findFirst().orElse(null);
        }

        List<TopoNode> nodes = new ArrayList<>();
        List<TopoLink> links = new ArrayList<>();
        Map<String, String> idByAddress = new HashMap<>();
        Map<String, Device> deviceById = new HashMap<>();
        Map<String, String> groupById = new HashMap<>();
        Map<String, List<Device>> byGroup = new LinkedHashMap<>();
        List<TopoNode> hosts = new ArrayList<>();
        String gatewayId = null;
        boolean youShown = false;

        for (Device device : devices) {
            String address = device.address();
            if (youAddress != null && youAddress.equals(address) && !deviceById.containsKey(YOU)) {
                deviceById.put(YOU, device);
                idByAddress.putIfAbsent(address, YOU);
                continue;
            }
            String id = DEVICE_PREFIX + device.id();
            deviceById.put(id, device);
            idByAddress.putIfAbsent(address, id);
            NodeStatus status = DeviceStatus.of(device);
            String label = device.displayName();
            String sublabel = label.equals(address) ? "" : address;
            boolean isGateway = gatewayId == null
                    && (device.gateway() || (gatewayAddress != null && gatewayAddress.equals(address)));
            if (isGateway) {
                gatewayId = id;
                nodes.add(new TopoNode(id, label, sublabel, NodeRole.GATEWAY, status, 1, ""));
                continue;
            }
            String group = groupOf(address, interfaces);
            groupById.put(id, group);
            byGroup.computeIfAbsent(group, g -> new ArrayList<>()).add(device);
            hosts.add(new TopoNode(id, label, sublabel, NodeRole.HOST, status, weight(device), group));
        }
        if (gatewayId == null && gatewayAddress != null) {
            gatewayId = GATEWAY;
            idByAddress.putIfAbsent(gatewayAddress, GATEWAY);
            nodes.add(new TopoNode(GATEWAY, "Gateway", gatewayAddress, NodeRole.GATEWAY, NodeStatus.UNKNOWN, 1, ""));
        }
        if (youAddress != null) {
            youShown = true;
            idByAddress.putIfAbsent(youAddress, YOU);
            String group = groupOf(youAddress, interfaces);
            nodes.add(new TopoNode(YOU, "This computer", youAddress, NodeRole.THIS_COMPUTER, NodeStatus.ONLINE, 1, group));
            if (gatewayId != null) {
                links.add(new TopoLink(YOU, gatewayId));
            }
        }
        boolean hubs = needsHubs(byGroup);
        if (hubs) {
            for (Map.Entry<String, List<Device>> entry : byGroup.entrySet()) {
                String hubId = GROUP_PREFIX + entry.getKey();
                int count = entry.getValue().size();
                nodes.add(new TopoNode(hubId, entry.getKey(), count + (count == 1 ? " device" : " devices"),
                        NodeRole.GROUP, NodeStatus.ONLINE, 1, entry.getKey()));
                if (gatewayId != null) {
                    links.add(new TopoLink(hubId, gatewayId));
                }
            }
        }
        for (TopoNode host : hosts) {
            nodes.add(host);
            String to = hubs ? GROUP_PREFIX + host.group() : gatewayId;
            if (to != null) {
                links.add(new TopoLink(host.id(), to));
            }
        }
        return new MapModel(new TopologyGraph(nodes, links), devices, idByAddress, deviceById, groupById, byGroup,
                youShown ? youAddress : null, you == null ? null : you.name(), gatewayAddress);
    }

    /**
     * Hubs only where they explain something: two or more subnets with at least two devices each.
     * A lone device in another subnet (an IPv6-only speaker) still gets its own sector.
     */
    static boolean needsHubs(Map<String, List<Device>> byGroup) {
        return byGroup.values().stream().filter(list -> list.size() >= 2).count() >= 2;
    }

    TopologyGraph graph() {
        return graph;
    }

    /** Every device of the inventory, most recently seen first. */
    List<Device> devices() {
        return devices;
    }

    /** The map node standing for this address, or null when the map does not know it. */
    String idOf(String address) {
        return address == null ? null : idByAddress.get(address);
    }

    /** The device a node stands for; empty for hubs, aggregates and a gateway that is not in the inventory. */
    Optional<Device> device(String nodeId) {
        return Optional.ofNullable(nodeId == null ? null : deviceById.get(nodeId));
    }

    /** The node id of a device. */
    String idOf(Device device) {
        if (device == null) {
            return null;
        }
        Device you = deviceById.get(YOU);
        if (you != null && you.id() == device.id()) {
            return YOU;
        }
        return DEVICE_PREFIX + device.id();
    }

    /** Hub and aggregate ids name a group, not a device. */
    static boolean isGroup(String nodeId) {
        return nodeId != null && (nodeId.startsWith(GROUP_PREFIX) || nodeId.startsWith(AGGREGATE_PREFIX));
    }

    /** The subnet a hub or aggregate stands for; blank for the aggregate of everything else. */
    static String groupName(String nodeId) {
        if (nodeId.startsWith(GROUP_PREFIX)) {
            return nodeId.substring(GROUP_PREFIX.length());
        }
        if (nodeId.startsWith(AGGREGATE_PREFIX)) {
            String rest = nodeId.substring(AGGREGATE_PREFIX.length());
            return rest.startsWith(" ") ? "" : rest;
        }
        return "";
    }

    /** The devices of a group; for the aggregate of everything else, every host. */
    List<Device> groupDevices(String group) {
        if (group == null || group.isBlank()) {
            return devicesByGroup.values().stream().flatMap(List::stream).toList();
        }
        return devicesByGroup.getOrDefault(group, List.of());
    }

    String groupOfNode(String nodeId) {
        return groupById.get(nodeId);
    }

    String youAddress() {
        return youAddress;
    }

    String youConnection() {
        return youConnection;
    }

    String gatewayAddress() {
        return gatewayAddress;
    }

    /** 0..1 from the open ports: {@value #FULL_WEIGHT_PORTS} or more is full weight. */
    static double weight(Device device) {
        return Math.min(1.0, device.openPorts().size() / (double) FULL_WEIGHT_PORTS);
    }

    /** The connection that carries the default route, else the first one that is up and has an IPv4 address. */
    static LocalInterface thisComputer(List<LocalInterface> interfaces) {
        LocalInterface fallback = null;
        for (LocalInterface each : interfaces) {
            if (!each.up() || each.loopback() || each.ipv4() == null) {
                continue;
            }
            if (each.carriesDefaultRoute()) {
                return each;
            }
            if (fallback == null) {
                fallback = each;
            }
        }
        return fallback;
    }

    /**
     * The subnet an address belongs to, in CIDR form: the network of this computer's connection
     * that holds it, else its /24 (IPv4) or /64 (IPv6). "Other" when it is not an address.
     */
    static String groupOf(String address, List<LocalInterface> interfaces) {
        long v4 = ipv4(address);
        if (v4 >= 0) {
            for (LocalInterface each : interfaces) {
                long own = each.ipv4() == null ? -1 : ipv4(each.ipv4());
                int prefix = each.prefixLength();
                if (own < 0 || each.loopback() || prefix < 8 || prefix > 32) {
                    continue;
                }
                long mask = prefix == 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
                if ((own & mask) == (v4 & mask)) {
                    return dotted(v4 & mask) + "/" + prefix;
                }
            }
            return dotted(v4 & 0xFFFFFF00L) + "/24";
        }
        int[] v6 = ipv6(address);
        if (v6 != null) {
            return String.format(Locale.ROOT, "%x:%x:%x:%x::/64", v6[0], v6[1], v6[2], v6[3]);
        }
        return "Other";
    }

    /** The address as an unsigned 32-bit number, or -1. */
    static long ipv4(String text) {
        if (text == null) {
            return -1;
        }
        String[] parts = text.trim().split("\\.", -1);
        if (parts.length != 4) {
            return -1;
        }
        long value = 0;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3 || !part.chars().allMatch(Character::isDigit)) {
                return -1;
            }
            int octet = Integer.parseInt(part);
            if (octet > 255) {
                return -1;
            }
            value = (value << 8) | octet;
        }
        return value;
    }

    /** The eight groups of an IPv6 literal (a zone after % is ignored), or null. */
    static int[] ipv6(String text) {
        if (text == null || text.indexOf(':') < 0) {
            return null;
        }
        String literal = text.trim();
        int zone = literal.indexOf('%');
        if (zone >= 0) {
            literal = literal.substring(0, zone);
        }
        int gap = literal.indexOf("::");
        if (gap != literal.lastIndexOf("::")) {
            return null;
        }
        List<String> head = split(gap < 0 ? literal : literal.substring(0, gap));
        List<String> tail = gap < 0 ? List.of() : split(literal.substring(gap + 2));
        if (head == null || tail == null) {
            return null;
        }
        int missing = 8 - head.size() - tail.size();
        if ((gap < 0 && missing != 0) || (gap >= 0 && missing < 1)) {
            return null;
        }
        int[] groups = new int[8];
        int i = 0;
        for (String part : head) {
            groups[i++] = Integer.parseInt(part, 16);
        }
        i += missing;
        for (String part : tail) {
            groups[i++] = Integer.parseInt(part, 16);
        }
        return groups;
    }

    private static List<String> split(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        List<String> parts = new ArrayList<>();
        for (String part : text.split(":", -1)) {
            if (part.isEmpty() || part.length() > 4 || !part.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
                return null;
            }
            parts.add(part);
        }
        return parts;
    }

    private static String dotted(long value) {
        return ((value >> 24) & 255) + "." + ((value >> 16) & 255) + "." + ((value >> 8) & 255) + "." + (value & 255);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    /** Addresses that appear in more than one map, for tests. */
    Set<String> knownAddresses() {
        return new LinkedHashSet<>(idByAddress.keySet());
    }
}
