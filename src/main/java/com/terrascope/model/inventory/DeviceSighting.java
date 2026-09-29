package com.terrascope.model.inventory;

import java.time.Instant;
import java.util.List;

/** One scan in which a device was seen. */
public record DeviceSighting(long scanId, Instant at, String address, List<Integer> openPorts) {

    public DeviceSighting {
        openPorts = List.copyOf(openPorts);
    }
}
