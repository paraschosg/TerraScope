package com.terrascope.fx3d.signal;

import com.terrascope.fx3d.kit.AddressLiteral;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.map.MapLink;
import com.terrascope.fx3d.map.MapNode;
import com.terrascope.fx3d.map.MapPicture;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSecurity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Places nearby Wi-Fi networks around this computer: the stronger a network's signal, the closer
 * to the centre (one ring per 10 dB, from -50 to -90 dBm); its bearing follows from the address
 * of its strongest radio and stays while the network stays. Colour shows the band of the
 * strongest radio, shape the protection: a sphere for WPA2 or better, a prism for outdated
 * protection (WEP, WPA), a sphere with a ring on the ground for an open network. The network this
 * computer is connected to sits in front of it, joined to it, labelled "yours". At most {@value #CAP}
 * networks are drawn, the strongest. Not thread-safe.
 */
public final class SignalLayout {

    public static final int CAP = 40;
    public static final String THIS_COMPUTER = "this computer";
    /** The ring dBm values, strongest first. */
    public static final List<Integer> RING_DBM = List.of(-50, -60, -70, -80, -90);
    /** Units per dB of distance from -30 dBm. */
    static final double UNITS_PER_DB = 8;
    static final double NEAREST = 80;
    static final double FARTHEST = 500;
    static final double CENTRE_HEIGHT = 24;
    static final double LOWEST = 10;
    static final double HIGHEST = 26;
    private static final double SPACING = 28;
    private static final double MARGIN = 24;
    /** Bearing of the connected network: towards the viewer. */
    static final double OWN_BEARING = 1.5 * Math.PI;

    private final Map<String, Double> bearings = new HashMap<>();

    /** The distance from the centre for a signal strength. */
    public static double radiusOf(int dbm) {
        return Math.clamp((-dbm - 30) * UNITS_PER_DB, NEAREST, FARTHEST);
    }

    /** The shape cue of a protection. */
    public static MapNode.Marker markerOf(WifiSecurity security) {
        return switch (security) {
            case OPEN -> MapNode.Marker.RING;
            case WEP, WPA -> MapNode.Marker.TRIANGLE;
            default -> MapNode.Marker.DISC;
        };
    }

    /** "-58 dBm · 5 GHz · WPA2". */
    public static String detailOf(WifiNetwork network) {
        WifiAccessPoint best = network.strongest();
        return best.signalDbm() + " dBm · " + best.band().label() + " · " + network.security().label();
    }

    public MapPicture layOut(List<WifiNetwork> networks) {
        List<WifiNetwork> shown = networks.stream()
                .sorted((a, b) -> WifiNetwork.STRONGEST_FIRST.compare(a.strongest(), b.strongest()))
                .limit(CAP).toList();
        bearings.keySet().retainAll(shown.stream().map(WifiNetwork::id).toList());
        List<MapNode> nodes = new ArrayList<>();
        List<MapLink> links = new ArrayList<>();
        nodes.add(new MapNode(THIS_COMPUTER, "You", "", NodeRole.THIS_COMPUTER, NodeStatus.ONLINE, 0, 0,
                CENTRE_HEIGHT, MapNode.radiusOf(NodeRole.THIS_COMPUTER, 1), false));
        List<double[]> placed = new ArrayList<>();
        List<WifiNetwork> ordered = new ArrayList<>(shown);
        ordered.sort((a, b) -> Boolean.compare(b.connected(), a.connected()));
        for (WifiNetwork network : ordered) {
            WifiAccessPoint best = network.strongest();
            double radius = radiusOf(best.signalDbm());
            double bearing = bearingOf(network, radius, placed);
            double x = radius * Math.cos(bearing);
            double z = radius * Math.sin(bearing);
            placed.add(new double[] {x, z});
            double weight = Math.min(1, (network.accessPoints().size() - 1) / 3.0);
            MapNode.Look look = new MapNode.Look(ScenePalette.of(best.band()), markerOf(network.security()));
            String label = network.connected() ? network.displayName() + " · yours" : network.displayName();
            nodes.add(new MapNode(network.id(), label, detailOf(network), NodeRole.HOST,
                    NodeStatus.ONLINE, x, z, heightOf(network), markerRadius(weight), false, look));
            if (network.connected()) {
                links.add(new MapLink(THIS_COMPUTER, network.id(), true));
            }
        }
        List<Double> rings = RING_DBM.stream().map(SignalLayout::radiusOf).toList();
        return MapPicture.of(nodes, links, rings, FARTHEST + MARGIN);
    }

    /** Markers are larger than map hosts: the signal map is small and has few of them. */
    static double markerRadius(double weight) {
        return 9 + 5 * Math.clamp(weight, 0.0, 1.0);
    }

    private double bearingOf(WifiNetwork network, double radius, List<double[]> placed) {
        Double known = bearings.get(network.id());
        if (known != null) {
            return known;
        }
        // Your own network sits in front of this computer, where its label never meets "You".
        double preferred = network.connected() ? OWN_BEARING
                : AddressLiteral.stableFraction(network.strongest().bssid()) * 2 * Math.PI;
        double step = SPACING / radius;
        double chosen = preferred;
        int tries = (int) Math.floor(2 * Math.PI / step);
        for (int probe = 0; probe < tries; probe++) {
            double candidate = preferred + probe * step;
            if (free(radius * Math.cos(candidate), radius * Math.sin(candidate), placed)) {
                chosen = candidate;
                break;
            }
        }
        double normalised = chosen % (2 * Math.PI);
        bearings.put(network.id(), normalised);
        return normalised;
    }

    private static boolean free(double x, double z, List<double[]> placed) {
        for (double[] other : placed) {
            if (Math.hypot(x - other[0], z - other[1]) < SPACING) {
                return false;
            }
        }
        return true;
    }

    private static double heightOf(WifiNetwork network) {
        return LOWEST + (HIGHEST - LOWEST) * AddressLiteral.stableFraction(network.id() + "#height");
    }
}
