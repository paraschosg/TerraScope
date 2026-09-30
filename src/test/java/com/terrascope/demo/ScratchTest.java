package com.terrascope.demo;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

class ScratchTest {

    @Test
    void measure() {
        for (SampleTraffic.Profile profile : SampleTraffic.Profile.values()) {
            long start = 1_700_000_000_000_000_000L;
            SampleTraffic traffic = new SampleTraffic(42, start, profile);
            long t0 = System.nanoTime();
            int n = 0;
            long bytes = 0;
            SampleTraffic.Frame f;
            long end = start + 60_000_000_000L;
            Map<com.terrascope.model.capture.ProtocolKind, Integer> kinds = new EnumMap<>(com.terrascope.model.capture.ProtocolKind.class);
            int malformed = 0;
            while ((f = traffic.next()).timestampNanos() < end) {
                n++;
                bytes += f.bytes().length;
                Dissection d = PacketDissector.dissect(f.bytes(), f.bytes().length, null, false);
                kinds.merge(d.kind, 1, Integer::sum);
                if (d.malformed) malformed++;
            }
            long t1 = System.nanoTime();
            System.out.printf("%s: %d packets/60s (%.1f pps), %d bytes, gen+dissect %.1f ms, %.2f us/pkt malformed=%d %s%n",
                    profile, n, n / 60.0, bytes, (t1 - t0) / 1e6, (t1 - t0) / 1e3 / Math.max(1, n), malformed, kinds);
        }
        SampleTraffic traffic = new SampleTraffic(7, 0, SampleTraffic.Profile.EVERYDAY);
        long t0 = System.nanoTime();
        for (int i = 0; i < 5000; i++) {
            SampleTraffic.Frame f = traffic.next();
            PacketDissector.dissect(f.bytes(), f.bytes().length, null, true);
        }
        System.out.printf("detail 5000: %.1f ms%n", (System.nanoTime() - t0) / 1e6);
    }
}
