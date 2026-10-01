package com.terrascope.fx3d.radar;

import com.terrascope.fx3d.kit.AddressLiteral;
import com.terrascope.fx3d.traffic.TrafficModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What the scan radar shows (docs/DESIGN.md §G, Scan progress): the fraction done, whether the
 * sweep turns, and a blip for every host found. A host's place follows from its address alone:
 * the bearing is the position of its last byte in a /24, the ring is 1 + (that byte mod 4). Two
 * addresses with the same last byte share a blip, and above {@value #BLIP_CAP} blips a new host
 * joins the nearest blip; such a blip is a cluster. Where everything is at a moment follows from
 * the scene time. Not thread-safe.
 */
public final class RadarModel {

    public static final double DISC_RADIUS = 400;
    public static final int RINGS = 4;
    public static final int BLIP_CAP = 254;
    /** Places on the disc: one per value of the last byte. */
    public static final int SLOTS = 256;
    /** Height of the stem a blip stands on. */
    public static final double STEM = 16;
    public static final double SWEEP_DEGREES = 75;
    public static final double SWEEP_TURN_SECONDS = 4;
    public static final double GROW_SECONDS = 0.45;
    public static final double RIPPLE_SECONDS = 1.2;
    public static final double RIPPLE_FROM = 14;
    public static final double RIPPLE_TO = 60;
    public static final int RIPPLES = 6;
    public static final double HUB_RADIUS = 13;

    private static final double SMALLEST_BLIP = 6;
    private static final double BLIP_PER_PORT = 0.5;
    private static final double LARGEST_BLIP = 12;

    /** A mark on the disc. */
    public static final class Blip {
        private final int slot;
        private final String key;
        private final List<String> addresses = new ArrayList<>();
        private String label;
        private int openPorts;
        private boolean fresh;
        private final double foundAt;

        private Blip(int slot, String address, double foundAt) {
            this.slot = slot;
            this.key = "blip:" + slot;
            this.addresses.add(address);
            this.foundAt = foundAt;
        }

        public int slot() {
            return slot;
        }

        /** Identity of the blip for picking and labels. */
        public String key() {
            return key;
        }

        /** The address the blip was made for. */
        public String address() {
            return addresses.getFirst();
        }

        public List<String> addresses() {
            return Collections.unmodifiableList(addresses);
        }

        public boolean cluster() {
            return addresses.size() > 1;
        }

        public boolean fresh() {
            return fresh;
        }

        public int openPorts() {
            return openPorts;
        }

        /** Scene time the blip appeared; minus infinity for a blip that appeared without animation. */
        public double foundAt() {
            return foundAt;
        }

        /** Bearing in radians: 0 at the far edge of the disc, growing clockwise seen from above. */
        public double bearing() {
            return bearingOf(slot);
        }

        public double distance() {
            return distanceOf(slot);
        }

        /** World position on the ground; the blip floats {@link #STEM} above it. */
        public double x() {
            return Math.sin(bearing()) * distance();
        }

        public double z() {
            return Math.cos(bearing()) * distance();
        }

        /** Radius of the blip at full size. */
        public double radius() {
            return Math.min(LARGEST_BLIP, SMALLEST_BLIP + BLIP_PER_PORT * Math.max(0, openPorts));
        }

        /** What the label says. */
        public String text() {
            String name = label == null || label.isBlank() || label.equals(address())
                    ? address()
                    : label.strip() + " · " + address();
            if (cluster()) {
                name = name + " +" + (addresses.size() - 1);
            }
            return fresh ? name + " NEW" : name;
        }

        /** 0 before the blip appeared, 1 when it has its full size. */
        public double growth(double time) {
            if (foundAt == Double.NEGATIVE_INFINITY) {
                return 1;
            }
            double share = Math.clamp((time - foundAt) / GROW_SECONDS, 0.0, 1.0);
            return 1 - (1 - share) * (1 - share);
        }
    }

    private final Map<String, Blip> blipByAddress = new HashMap<>();
    private final Blip[] blipBySlot = new Blip[SLOTS];
    private final List<Blip> blips = new ArrayList<>();
    private double progress;
    private boolean scanning;
    private String selectedKey;
    private long version;

    /** Back to no hosts, no progress, not scanning. */
    public void reset() {
        blipByAddress.clear();
        java.util.Arrays.fill(blipBySlot, null);
        blips.clear();
        progress = 0;
        scanning = false;
        selectedKey = null;
        version++;
    }

    /** @param fraction 0..1; values outside are clamped, not a number counts as 0 */
    public void setProgress(double fraction) {
        double next = Double.isNaN(fraction) ? 0 : Math.clamp(fraction, 0.0, 1.0);
        if (next != progress) {
            progress = next;
            version++;
        }
    }

    public double progress() {
        return progress;
    }

    public void setScanning(boolean scanning) {
        if (scanning != this.scanning) {
            this.scanning = scanning;
            version++;
        }
    }

    public boolean scanning() {
        return scanning;
    }

    /**
     * Marks a host or updates its mark.
     *
     * @param time    scene time now
     * @param animate true = a new blip grows and, when fresh, sends a ripple
     * @return the blip that shows the host, or null for an address that is null or blank
     */
    public Blip hostFound(String address, String label, int openPorts, boolean fresh, double time, boolean animate) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String canonical = TrafficModel.canonical(address);
        Blip blip = blipByAddress.get(canonical);
        if (blip == null) {
            int slot = AddressLiteral.lowByte(canonical);
            blip = blipBySlot[slot];
            if (blip == null && blips.size() >= BLIP_CAP) {
                blip = nearest(slot);
            }
            if (blip == null) {
                blip = new Blip(slot, canonical, animate ? time : Double.NEGATIVE_INFINITY);
                blipBySlot[slot] = blip;
                blips.add(blip);
            } else {
                blip.addresses.add(canonical);
            }
            blipByAddress.put(canonical, blip);
        }
        if (blip.address().equals(canonical)) {
            blip.label = label;
            blip.openPorts = openPorts;
            blip.fresh = fresh;
        } else {
            blip.fresh |= fresh;
        }
        version++;
        return blip;
    }

    /** Selects the blip that shows this address; null or an unknown address clears the selection. */
    public void select(String address) {
        Blip blip = address == null ? null : blipByAddress.get(TrafficModel.canonical(address));
        selectKey(blip == null ? null : blip.key());
    }

    public void selectKey(String key) {
        String next = key != null && blipByKey(key) != null ? key : null;
        if (!Objects.equals(next, selectedKey)) {
            selectedKey = next;
            version++;
        }
    }

    public Blip selected() {
        return selectedKey == null ? null : blipByKey(selectedKey);
    }

    public Blip blipByKey(String key) {
        if (key == null || !key.startsWith("blip:")) {
            return null;
        }
        try {
            int slot = Integer.parseInt(key.substring(5));
            return slot >= 0 && slot < SLOTS ? blipBySlot[slot] : null;
        } catch (NumberFormatException notABlip) {
            return null;
        }
    }

    /** Blips in the order they appeared. */
    public List<Blip> blips() {
        return Collections.unmodifiableList(blips);
    }

    /** Grows by one with every change that is not a matter of time. */
    public long version() {
        return version;
    }

    /** Bearing of the sweep's leading edge at this time, in radians, clockwise from the far edge. */
    public static double sweepBearing(double time) {
        return (time / SWEEP_TURN_SECONDS % 1) * 2 * Math.PI;
    }

    /**
     * The fresh blips whose ripple runs at this time, newest first.
     *
     * @param out receives at most {@link #RIPPLES} blips
     * @return how many were written
     */
    public int ripples(double time, Blip[] out) {
        int count = 0;
        for (int i = blips.size() - 1; i >= 0 && count < Math.min(RIPPLES, out.length); i--) {
            Blip blip = blips.get(i);
            double age = time - blip.foundAt;
            if (blip.fresh && age >= 0 && age < RIPPLE_SECONDS) {
                out[count++] = blip;
            }
        }
        return count;
    }

    /** True while a blip still grows or a ripple still runs at this time. */
    public boolean settling(double time) {
        for (int i = blips.size() - 1; i >= 0; i--) {
            Blip blip = blips.get(i);
            if (time - blip.foundAt < Math.max(GROW_SECONDS, RIPPLE_SECONDS)) {
                return true;
            }
        }
        return false;
    }

    /** Hosts found, clusters counted with all their addresses. */
    public int hostCount() {
        return blipByAddress.size();
    }

    public int freshCount() {
        int count = 0;
        for (Blip blip : blips) {
            count += blip.fresh ? 1 : 0;
        }
        return count;
    }

    public static double bearingOf(int slot) {
        return 2 * Math.PI * slot / SLOTS;
    }

    /** Blips of ring n (1..4) stand in the middle of the band between range rings n - 1 and n. */
    public static double distanceOf(int slot) {
        int ring = 1 + Math.floorMod(slot, RINGS);
        return (ring - 0.5) * DISC_RADIUS / RINGS;
    }

    private Blip nearest(int slot) {
        Blip best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (Blip blip : blips) {
            int apart = Math.abs(blip.slot - slot);
            apart = Math.min(apart, SLOTS - apart);
            if (apart < bestDistance) {
                bestDistance = apart;
                best = blip;
            }
        }
        return best;
    }
}
