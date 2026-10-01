package com.terrascope.fx3d.testing;

import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.topology.TopoLink;
import com.terrascope.model.topology.TopoNode;
import com.terrascope.model.topology.TopologyGraph;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Believable networks for tests and pictures; the same seed gives the same network. */
public final class SampleGraphs {

    public static final String GATEWAY_ID = "gw";
    public static final String YOU_ID = "you";

    private static final String[] NAMES = {
        "desk-pc", "printer", "nas", "tv-lounge", "phone-anna", "laptop-work", "camera-door", "thermostat",
        "speaker", "tablet", "router-ap2", "console", "watch", "doorbell", "hub-lights", "raspberrypi",
    };

    private SampleGraphs() {
    }

    /**
     * A gateway, this computer and {@code nodes - 2 - groups} hosts in {@code groups} subnets. With
     * more than one group every subnet has a hub; hosts link to their hub or to the gateway.
     *
     * @param nodes total number of nodes, at least 2
     */
    public static TopologyGraph network(int nodes, int groups, long seed) {
        Random random = new Random(seed);
        List<TopoNode> list = new ArrayList<>();
        List<TopoLink> links = new ArrayList<>();
        list.add(new TopoNode(GATEWAY_ID, "gateway", "192.168.1.1", NodeRole.GATEWAY, NodeStatus.ONLINE, 1, ""));
        list.add(new TopoNode(YOU_ID, "this computer", "192.168.1.42", NodeRole.THIS_COMPUTER,
                NodeStatus.ONLINE, 1, subnet(0)));
        links.add(new TopoLink(YOU_ID, GATEWAY_ID));
        boolean hubs = groups > 1;
        if (hubs) {
            for (int g = 0; g < groups; g++) {
                String hubId = "hub-" + g;
                list.add(new TopoNode(hubId, subnet(g), "switch", NodeRole.GROUP, NodeStatus.ONLINE, 1, subnet(g)));
                links.add(new TopoLink(hubId, GATEWAY_ID));
            }
        }
        int hosts = nodes - list.size();
        for (int i = 0; i < hosts; i++) {
            int group = groups <= 1 ? 0 : (int) Math.floor(Math.pow(random.nextDouble(), 1.4) * groups);
            String address = address(group, 2 + i / Math.max(1, groups));
            String id = "host-" + i;
            boolean named = random.nextDouble() < 0.35;
            String label = named ? NAMES[random.nextInt(NAMES.length)] + "-" + (i % 97) : address;
            String sublabel = named ? address : "";
            double roll = random.nextDouble();
            NodeStatus status = roll < 0.08 ? NodeStatus.NEW
                    : roll < 0.18 ? NodeStatus.OFFLINE
                    : roll < 0.22 ? NodeStatus.UNKNOWN
                    : NodeStatus.ONLINE;
            double weight = Math.pow(random.nextDouble(), 2.2);
            list.add(new TopoNode(id, label, sublabel, NodeRole.HOST, status, weight, subnet(group)));
            links.add(new TopoLink(id, hubs ? "hub-" + group : GATEWAY_ID));
        }
        return new TopologyGraph(list, links);
    }

    private static String subnet(int group) {
        return switch (group % 4) {
            case 0 -> "192.168.1.0/24";
            case 1 -> "192.168.20.0/24";
            case 2 -> "10.0.0.0/24";
            default -> "172.16." + group + ".0/24";
        };
    }

    private static String address(int group, int index) {
        String prefix = switch (group % 4) {
            case 0 -> "192.168.1.";
            case 1 -> "192.168.20.";
            case 2 -> "10.0.0.";
            default -> "172.16." + group + ".";
        };
        return prefix + (index % 254 + 1);
    }
}
