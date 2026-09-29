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
 * @param gateway    true when it is the default gateway of a scanned network
 * @param recent     true when first seen within the last seven days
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
        boolean recent) {

    public Device {
        openPorts = List.copyOf(openPorts);
        notes = notes == null ? "" : notes;
    }

    /** The best human name: label, else hostname, else vendor + address, else address. */
    public String displayName() {
        if (label != null && !label.isBlank()) {
            return label;
        }
        if (hostname != null && !hostname.isBlank()) {
            return hostname;
        }
        return address;
    }
}
