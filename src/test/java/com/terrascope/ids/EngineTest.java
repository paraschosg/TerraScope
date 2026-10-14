package com.terrascope.ids;

import com.terrascope.ids.detect.ArpWatch;
import com.terrascope.ids.detect.BeaconWatch;
import com.terrascope.ids.detect.DhcpWatch;
import com.terrascope.ids.detect.DnsWatch;
import com.terrascope.ids.detect.ScanWatch;
import com.terrascope.ids.detect.Watcher;
import com.terrascope.ids.packet.Decoder;
import com.terrascope.ids.rules.Variables;
import com.terrascope.model.ids.IdsAlert;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineTest {

    private static final long SECOND = 1_000_000_000L;
    private static final String ME = "192.168.1.42";
    private static final String ROUTER = "192.168.1.1";

    private final List<IdsAlert> raised = new ArrayList<>();
    private final Set<Long> muted = new HashSet<>();
    private final Set<String> off = new HashSet<>();
    private final RuleStore rules = new RuleStore(null, Variables.defaults(List.of("192.168.1.0/24")));
    private final IdsEngine engine = new IdsEngine(rules::index, IdsModule.watchers(), id -> !off.contains(id),
            muted::contains, () -> new Watcher.Context(Set.of(ME), ROUTER), raised::add);

    private void feed(byte[] frame, long nanos) {
        engine.inspect(frame, nanos, Decoder.Link.AUTO);
    }

    private List<Long> sids() {
        return raised.stream().map(IdsAlert::sid).toList();
    }

    @Test
    void builtInRulesCatchPlainTextPasswordsAndMaskThem() {
        long t = 1_000 * SECOND;
        feed(Frames.tcp(ME, 51000, "10.9.9.9", 21, 0x02, ""), t);
        feed(Frames.tcp("10.9.9.9", 21, ME, 51000, 0x12, ""), t + 1);
        feed(Frames.tcp(ME, 51000, "10.9.9.9", 21, 0x10, ""), t + 2);
        feed(Frames.tcp(ME, 51000, "10.9.9.9", 21, 0x18, "USER alex\r\n"), t + 3);
        feed(Frames.tcp(ME, 51000, "10.9.9.9", 21, 0x18, "PASS correct horse battery\r\n"), t + 4);
        assertEquals(List.of(8_000_010L), sids());
        IdsAlert alert = raised.getFirst();
        assertEquals("Password sent in plain text (FTP)", alert.signature());
        assertEquals(IdsAlert.Severity.MEDIUM, alert.severity());
        assertEquals("PASS " + Redaction.MASK, alert.evidence());
        assertFalse(alert.evidence().contains("horse"));
        assertTrue(alert.rule().startsWith("alert tcp $HOME_NET any -> any 21"));

        raised.clear();
        feed(Frames.tcp(ME, 51500, "93.184.216.34", 80, 0x18, "GET /secret HTTP/1.1\r\nHost: example.com\r\n"
                + "Authorization: Basic YWxleDpodW50ZXIy\r\nCookie: session=abcdef\r\n\r\n"), t + 5);
        assertEquals(List.of(8_000_014L), sids());
        String evidence = raised.getFirst().evidence();
        assertTrue(evidence.contains("Authorization: Basic " + Redaction.MASK), evidence);
        assertTrue(evidence.contains("Cookie: " + Redaction.MASK), evidence);
        assertFalse(evidence.contains("YWxleDpodW50ZXIy"));
        assertFalse(evidence.contains("abcdef"));
    }

    @Test
    void repeatsAreFoldedAndHandedOutOnFlush() {
        String eicar = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        for (int i = 0; i < 5; i++) {
            feed(Frames.tcp("93.184.216.34", 80, ME, 51600, 0x18, "HTTP/1.1 200 OK\r\n\r\n" + eicar), (2_000 + i) * SECOND);
        }
        assertEquals(List.of(8_000_001L), sids(), "one new alert");
        assertEquals(1, engine.alertCount());
        engine.flush();
        assertEquals(2, raised.size(), "the changed alert after the flush");
        assertEquals(5, raised.getLast().count());
        assertEquals(engine.alerts().getFirst().lastSeen(), IdsEngine.instant(2_004 * SECOND));
    }

    @Test
    void mutesAndDisabledDetectorsAreRespected() {
        muted.add(8_000_052L);
        feed(Frames.tcp(ME, 51700, "1.2.3.4", 6667, 0x02, ""), 3_000 * SECOND);
        feed(Frames.tcp("1.2.3.4", 6667, ME, 51700, 0x12, ""), 3_000 * SECOND + 1);
        feed(Frames.tcp(ME, 51700, "1.2.3.4", 6667, 0x10, ""), 3_000 * SECOND + 2);
        feed(Frames.tcp(ME, 51700, "1.2.3.4", 6667, 0x18, "NICK bot123\r\n"), 3_000 * SECOND + 3);
        assertTrue(raised.isEmpty(), "muted");
        off.add("arp-spoofing");
        feed(Frames.arpReply(Frames.MAC_B, ROUTER, Frames.MAC_A, ME), 3_001 * SECOND);
        feed(Frames.arpReply("66:66:66:66:66:66", ROUTER, Frames.MAC_A, ME), 3_002 * SECOND);
        assertTrue(raised.isEmpty(), "detector switched off");
    }

    @Test
    void arpSpoofingOfTheRouterIsHigh() {
        feed(Frames.arpReply(Frames.MAC_B, ROUTER, Frames.MAC_A, ME), 4_000 * SECOND);
        assertTrue(raised.isEmpty());
        feed(Frames.arpReply("66:66:66:66:66:66", ROUTER, Frames.MAC_A, ME), 4_010 * SECOND);
        assertEquals(List.of(ArpWatch.SID_MOVED), sids());
        assertEquals(IdsAlert.Severity.HIGH, raised.getFirst().severity());
        assertTrue(raised.getFirst().evidence().contains(Frames.MAC_B + ", now claims to be at 66:66:66:66:66:66"));
        assertEquals(IdsAlert.Origin.DETECTOR, raised.getFirst().origin());
    }

    @Test
    void aSecondDhcpServerIsRogue() {
        feed(Frames.dhcpOffer(ROUTER, "192.168.1.50", "AA:BB:CC:DD:EE:01"), 5_000 * SECOND);
        feed(Frames.dhcpOffer(ROUTER, "192.168.1.51", "AA:BB:CC:DD:EE:02"), 5_001 * SECOND);
        assertTrue(raised.isEmpty(), "the first server is the real one");
        feed(Frames.dhcpOffer("192.168.1.66", "192.168.1.200", "AA:BB:CC:DD:EE:03"), 5_002 * SECOND);
        assertEquals(List.of(DhcpWatch.SID_ROGUE), sids());
        assertEquals("192.168.1.66", raised.getFirst().source());
    }

    @Test
    void portScansAndSweeps() {
        for (int port = 1; port <= 30; port++) {
            feed(Frames.tcp("203.0.113.9", 40000, ME, port, 0x02, ""), 6_000 * SECOND + port * 1_000_000L);
        }
        assertEquals(List.of(8_000_032L, ScanWatch.SID_SCAN), sids(),
                "the scan touched SSH and Telnet, which the built-in rule reports too");
        assertEquals(IdsAlert.Severity.HIGH, raised.getLast().severity(), "from the internet");
        raised.clear();
        for (int host = 1; host <= 25; host++) {
            feed(Frames.tcp(ME, 40000, "192.168.1." + (100 + host), 22, 0x02, ""), 7_000 * SECOND + host * 1_000_000L);
        }
        assertEquals(List.of(ScanWatch.SID_SWEEP), sids());
        assertEquals(IdsAlert.Severity.INFO, raised.getFirst().severity(), "this computer: probably the Scanner");
    }

    @Test
    void steadyCheckInsAreBeaconing() {
        for (int i = 0; i < 9; i++) {
            long jitter = (i % 2 == 0 ? 1 : -1) * 300_000_000L;
            feed(Frames.tcp("192.168.1.20", 50000 + i, "198.51.100.7", 443, 0x02, ""), (8_000 + i * 60L) * SECOND + jitter);
        }
        assertEquals(List.of(BeaconWatch.SID_BEACON), sids());
        assertTrue(raised.getFirst().signature().endsWith("every 60 seconds"), raised.getFirst().signature());
        assertEquals(IdsAlert.Severity.LOW, raised.getFirst().severity());
    }

    @Test
    void dnsTunnellingAndUnsolicitedAnswers() {
        String longName = "a".repeat(40) + "b".repeat(20) + ".exfil.example.com";
        feed(Frames.dns(ME, 53000, ROUTER, 53, 1, longName, false, null), 9_000 * SECOND);
        assertEquals(List.of(DnsWatch.SID_LONG), sids());
        raised.clear();
        feed(Frames.dns(ME, 53001, ROUTER, 53, 2, "example.com", false, null), 9_020 * SECOND);
        feed(Frames.dns(ROUTER, 53, ME, 53001, 2, "example.com", true, "93.184.216.34"), 9_020 * SECOND + 1);
        assertTrue(raised.isEmpty(), "an answer to a question");
        feed(Frames.dns("192.168.1.66", 53, ME, 53002, 7, "bank.example", true, "6.6.6.6"), 9_021 * SECOND);
        assertEquals(List.of(DnsWatch.SID_UNSOLICITED), sids());
        assertTrue(raised.getFirst().evidence().contains("6.6.6.6"));
        java.util.Random random = new java.util.Random(1);
        raised.clear();
        for (int i = 0; i < 70; i++) {
            StringBuilder label = new StringBuilder();
            for (int j = 0; j < 24; j++) {
                label.append("abcdefghijklmnopqrstuvwxyz0123456789".charAt(random.nextInt(36)));
            }
            feed(Frames.dns(ME, 54000, ROUTER, 53, 100 + i, label + ".tunnel.example", false, null), (9_100 + i) * SECOND / 2);
        }
        assertEquals(List.of(DnsWatch.SID_RANDOM), sids());
    }

    @Test
    void redactionCoversTheUsualSecrets() {
        assertEquals("a1 LOGIN bob " + Redaction.MASK, Redaction.mask("a1 LOGIN bob s3cret"));
        assertEquals("AUTH PLAIN " + Redaction.MASK, Redaction.mask("AUTH PLAIN AGJvYgBzM2NyZXQ="));
        assertEquals("user=bob&password=" + Redaction.MASK + "&x=1", Redaction.mask("user=bob&password=hunter2&x=1"));
        assertEquals("Authorization: Bearer " + Redaction.MASK, Redaction.mask("Authorization: Bearer eyJhbGciOi"));
        assertEquals("ab.\ncd", Redaction.readable("ab\u0001\r\ncd".getBytes(StandardCharsets.ISO_8859_1), 0, 7));
    }
}
