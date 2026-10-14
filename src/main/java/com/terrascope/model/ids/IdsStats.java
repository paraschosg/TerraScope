package com.terrascope.model.ids;

import java.time.Instant;
import java.util.Objects;

/**
 * How a detection session is doing.
 *
 * @param source       "Wi-Fi", "capture.pcap"
 * @param live         true when watching an adapter, false for a file
 * @param running      false once stopped or the file is done
 * @param since        when it started
 * @param packets      packets inspected
 * @param bytes        bytes inspected
 * @param alerts       distinct alerts (folded)
 * @param rules        rules in use
 * @param packetsPerSecond over the last second; 0 for a file once read
 */
public record IdsStats(String source, boolean live, boolean running, Instant since, long packets, long bytes, int alerts,
                       int rules, double packetsPerSecond) {

    public IdsStats {
        source = Objects.requireNonNullElse(source, "");
        Objects.requireNonNull(since, "since");
    }
}
