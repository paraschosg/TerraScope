package com.terrascope.model.inventory;

import java.time.Instant;
import java.util.List;

/**
 * A device this account has seen, accumulated over scans. Identified by MAC address when one is
 * known, otherwise by IP address.
 *
 * @param address    last known IP address
 * @param mac        upper case, colon separated, or null
 * @param vendor     hardware vendor from the MAC prefix, or null
 * @param hostname   last resolved name, or null
 * @param label      name given by the user, or null
 * @param notes      free text by the user; never null
 * @param osFamily   best guess, or null
 * @param openPorts  TCP ports found open in the most recent scan that included the device, ascending
 * @param timesSeen  number of scans in which the device was up
 * @param gateway    true when a scan saw it as the default gateway of this computer
 * @param online     true when the device answered in the most recent recorded scan whose targets
 *                   covered its address
 * @param recent     true when first seen within the last seven days and not marked as known
 */
public record Device(
        long id,
        String address,
        String mac,
        String vendor,
        String hostname,
        String label,
        String notes,
        String osFamily,
        List<Integer> openPorts,
        Instant firstSeen,
        Instant lastSeen,
        int timesSeen,
        boolean gateway,
        boolean online,
        boolean recent) {

    public Device {
        openPorts = List.copyOf(openPorts);
        notes = notes == null ? "" : notes;
    }

    /** A guess at the kind of device, from what scans already saw. {@link DeviceType#UNKNOWN} when unclear. */
    public DeviceType type() {
        return DeviceClassifier.classify(this);
    }

    /** The best human name: label, else hostname, else vendor and address, else the address. */
    public String displayName() {
        if (label != null && !label.isBlank()) {
            return label;
        }
        if (hostname != null && !hostname.isBlank()) {
            return hostname;
        }
        if (vendor != null && !vendor.isBlank()) {
            return vendor + " " + address;
        }
        return address;
    }
}
