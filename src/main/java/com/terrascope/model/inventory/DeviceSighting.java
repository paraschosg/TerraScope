package com.terrascope.model.inventory;

import java.time.Instant;
import java.util.List;

/**
 * One scan in which a device was seen.
 *
 * @param scanId id of the scan in the history, or 0 when that scan is not kept (scan recording
 *               was off, or the scan was deleted)
 */
public record DeviceSighting(long scanId, Instant at, String address, List<Integer> openPorts) {

    public DeviceSighting {
        openPorts = List.copyOf(openPorts);
    }
}
