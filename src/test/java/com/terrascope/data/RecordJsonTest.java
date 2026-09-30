package com.terrascope.data;

import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.insights.ToolUsage;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.scan.TlsInfo;
import com.terrascope.model.scan.TransportProtocol;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordJsonTest {

    private static final Instant AT = Instant.parse("2026-09-29T08:00:00.123456789Z");

    private final RecordJson json = new RecordJson();

    private <T> void roundTrips(T record, Class<T> type) {
        String written = json.write(record);
        assertEquals(record, json.read(written, type).orElseThrow(), written);
    }

    @Test
    void aScanResultWithEveryKindOfComponentComesBackEqual() {
        TlsInfo tls = new TlsInfo("TLSv1.3", "TLS_AES_128_GCM_SHA256", "CN=router", "CN=router",
                List.of("router.lan", "192.168.1.1"), AT.minus(Duration.ofDays(400)), AT.plus(Duration.ofDays(5)),
                true, false, "EC 256", "SHA256withECDSA", "AB:CD", 1);
        ServiceInfo https = new ServiceInfo("https", "lighttpd", "1.4", null,
                "HTTP/1.1 200 OK\r\n\u0000\u001b[31m\u00e9\u4e2d\ud83d\ude00 \"quoted\" <b>", 90, "probe", tls,
                Map.of("server", "lighttpd", "title", "Login"));
        Host full = new Host("192.168.1.1", "ipv4", "AA:BB:CC:DD:EE:FF", "Acme", List.of("router.lan"),
                Host.Status.UP, "arp-response", 850, List.of(
                new PortResult(53, TransportProtocol.UDP, PortState.OPEN_FILTERED, "no-response", -1, null),
                new PortResult(443, TransportProtocol.TCP, PortState.OPEN, "syn-ack", 1200, https)),
                List.of(new PortGroup(TransportProtocol.TCP, PortState.CLOSED_FILTERED, 998, "timeout")),
                List.of(new OsGuess("Linux", null, 60, "heuristic", List.of("TTL 64", "ssh banner"))),
                true, "java", AT);
        Host bare = new Host("fe80::1%eth0", "ipv6", null, null, List.of(), Host.Status.DOWN, null, -1, List.of(),
                List.of(), List.of(), false, "nmap", null);
        ScanRequest request = new ScanRequest("192.168.1.0/24", "top100", "quick", ScanEngineKind.NMAP, true, true,
                true, true, ScanTiming.FAST, List.of("--max-retries", "1"), true);
        ScanResult result = new ScanResult("job-1", request, ScanState.FAILED, AT, null, List.of(full, bare),
                List.of(new Finding(Severity.HIGH, "tls-self-signed", "Self-signed", "seen", "192.168.1.1", 443,
                        "Replace it"), new Finding(null, null, null, null, null, null, null)),
                256, null, "It broke");

        roundTrips(result, ScanResult.class);
    }

    @Test
    void aCaptureSummaryWithMapsKeyedByEnumsAndAbsentTimesComesBackEqual() {
        CaptureSummary summary = new CaptureSummary("session-1", "capture.pcapng", false, null, AT, AT, null, null,
                0, 0, 0, Map.of(ProtocolKind.ICMPV6, 3L, ProtocolKind.MDNS, 4L), Map.of(ProtocolKind.ICMPV6, 300L),
                List.of(new Talker("ff02::fb", 4, 400)),
                List.of(new ConversationStat("a", 1, "b", 2, ProtocolKind.OTHER, 1, 2, 3, 4, Long.MIN_VALUE,
                        Long.MAX_VALUE)),
                null, null);

        roundTrips(summary, CaptureSummary.class);
        roundTrips(new CaptureRecord(7, summary.withSavedFile("C:\\Users\\jo\\Desktop\\grüße.pcap")),
                CaptureRecord.class);
        assertTrue(json.write(summary).contains("\"ICMPV6\""));
    }

    @Test
    void accountDeviceAndActivityRecordsComeBackEqual() {
        roundTrips(new UserAccount(1, "alex", "Alex \u00c5ngstr\u00f6m", AT, null, false), UserAccount.class);
        roundTrips(UserSettings.defaults().toBuilder().defaultTiming(ScanTiming.NORMAL).build(), UserSettings.class);
        roundTrips(new Device(3, "10.0.0.1", null, null, null, null, "", null, List.of(22, 80), AT, AT, 1, false,
                true, true), Device.class);
        roundTrips(new DeviceSighting(0, AT, "10.0.0.1", List.of()), DeviceSighting.class);
        roundTrips(new ActivityEntry(4, AT, ActivityKind.NOTICE, "Title", "", null), ActivityEntry.class);
        roundTrips(new ToolUsage("scanner", Duration.ofNanos(1_234_567_891_011L), 3), ToolUsage.class);
    }

    @Test
    void textThatIsNotTheRecordAnyMoreReadsAsNothing() {
        assertTrue(json.read("{ not json", ScanResult.class).isEmpty());
        assertTrue(json.read("{\"startedAt\": \"yesterday\"}", ScanResult.class).isEmpty());
        assertTrue(json.read("{\"at\": 5}", ActivityEntry.class).isEmpty());
    }
}
