package com.terrascope.model.capture;

import java.util.List;

/**
 * An adapter packets can be captured from.
 *
 * @param id           the capture driver's device name, e.g. "\Device\NPF_{…}"
 * @param name         friendly name, e.g. "Wi-Fi"; falls back to the description
 * @param description  driver description
 * @param addresses    IP addresses of the adapter, IPv4 first
 * @param mac          upper case, colon separated, or null
 * @param carriesDefaultRoute true for the adapter the computer reaches the internet through
 */
public record CaptureInterface(
        String id,
        String name,
        String description,
        List<String> addresses,
        String mac,
        boolean loopback,
        boolean up,
        boolean carriesDefaultRoute) {

    public CaptureInterface {
        addresses = List.copyOf(addresses);
    }
}
