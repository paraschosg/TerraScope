package com.terrascope.scan.nmap;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.Fixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs against real nmap 7.991 output recorded on this machine, plus one hand-written LAN fixture. */
class NmapXmlStreamParserTest {

    private static final Instant NOW = Instant.parse("2026-09-30T12:00:00Z");
    private static final NmapXmlStreamParser PARSER = new NmapXmlStreamParser(Clock.fixed(NOW, ZoneOffset.UTC));

    private record Parsed(List<NmapEvent> events, boolean complete) {

        <T extends NmapEvent> List<T> of(Class<T> type) {
            List<T> found = new ArrayList<>();
            for (NmapEvent event : events) {
                if (type.isInstance(event)) {
                    found.add(type.cast(event));
                }
            }
            return found;
        }

        <T extends NmapEvent> T one(Class<T> type) {
            List<T> found = of(type);
            assertEquals(1, found.size(), "expected exactly one " + type.getSimpleName());
            return found.getFirst();
        }
    }

    private static Parsed sample(String name) {
        return parse(Fixtures.stream("nmap/" + name));
    }

    private static Parsed parse(InputStream in) {
        List<NmapEvent> events = new ArrayList<>();
        boolean complete = PARSER.parse(in, events::add);
        return new Parsed(events, complete);
    }

    private static Parsed parse(String xml) {
        return parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static PortResult port(Host host, int port) {
        return host.ports().stream().filter(result -> result.port() == port).findFirst()
                .orElseThrow(() -> new AssertionError("no port " + port));
    }

    @Test
    void pingScanOfLocalhost() {
        Parsed parsed = sample("nmap-sn-localhost.xml");
        assertTrue(parsed.complete());
        NmapEvent.RunStarted start = parsed.one(NmapEvent.RunStarted.class);
        assertEquals("nmap", start.scanner());
        assertEquals("7.991", start.version());
        assertEquals("1.05", start.xmlOutputVersion());
        assertNotNull(start.start());
        assertTrue(start.arguments().contains("-sn"));

        Host host = parsed.one(NmapEvent.HostResult.class).host();
        assertEquals("127.0.0.1", host.address());
        assertEquals("ipv4", host.addressType());
        assertEquals(Host.Status.UP, host.status());
        assertEquals("localhost-response", host.statusReason());
        assertEquals(List.of("localhost"), host.hostnames());
        assertTrue(host.ports().isEmpty());
        assertTrue(host.otherPorts().isEmpty());
        assertNull(host.mac());
        assertEquals("nmap", host.engine());
        assertFalse(host.gateway(), "the engine decides that, not the parser");

        NmapEvent.RunFinished finished = parsed.one(NmapEvent.RunFinished.class);
        assertEquals("success", finished.exit());
        assertFalse(finished.failed());
        assertEquals(1, finished.hostsUp());
        assertEquals(0, finished.hostsDown());
        assertEquals(1, finished.hostsTotal());
        assertTrue(finished.elapsedSeconds() > 0);
        assertNull(finished.errorMessage());
        assertTrue(parsed.of(NmapEvent.Truncated.class).isEmpty());
    }

    @Test
    void connectAndVersionScanWithoutVerboseHasProgressButNoTaskBegin() {
        Parsed parsed = sample("nmap-sT-sV-p1-2000-localhost.xml");
        assertTrue(parsed.complete());
        NmapEvent.ScanInfo info = parsed.one(NmapEvent.ScanInfo.class);
        assertEquals("connect", info.type());
        assertEquals("tcp", info.protocol());
        assertEquals(2000, info.portCount());
        assertEquals("1-2000", info.ports());
        assertTrue(parsed.of(NmapEvent.TaskBegin.class).isEmpty(), "taskbegin is only written with -v");
        assertFalse(parsed.of(NmapEvent.TaskProgress.class).isEmpty());

        Host host = parsed.one(NmapEvent.HostResult.class).host();
        assertEquals(List.of(new PortGroup(TransportProtocol.TCP, PortState.CLOSED, 1997, "conn-refused")),
                host.otherPorts());
        assertEquals(3, host.ports().size());
        assertEquals(2000, host.probedPortCount());
        PortResult rpc = port(host, 135);
        assertEquals(PortState.OPEN, rpc.state());
        assertEquals(TransportProtocol.TCP, rpc.protocol());
        assertEquals("syn-ack", rpc.reason());
        assertEquals("msrpc", rpc.service().name());
        assertEquals("Microsoft Windows RPC", rpc.service().product());
        assertEquals("nmap-probed", rpc.service().method());
        assertEquals(10, rpc.service().confidence());
        assertEquals("Windows", rpc.service().attributes().get("ostype"));
        assertEquals("cpe:/o:microsoft:windows", rpc.service().attributes().get("cpe"));

        PortResult netbios = port(host, 137);
        assertEquals(PortState.FILTERED, netbios.state());
        assertEquals("admin-prohibited", netbios.reason());
        assertEquals("nmap-table", netbios.service().method());
        assertEquals(3, netbios.service().confidence());
        assertEquals(2, host.openPortCount());
        assertTrue(host.rttMicros() > 0);
    }

    @Test
    void verboseScanOfLocalListeners() {
        Parsed parsed = sample("nmap-sT-sV-v-listeners-localhost.xml");
        assertTrue(parsed.complete());
        List<NmapEvent.TaskBegin> begins = parsed.of(NmapEvent.TaskBegin.class);
        List<NmapEvent.TaskEnd> ends = parsed.of(NmapEvent.TaskEnd.class);
        assertEquals(begins.size(), ends.size());
        assertTrue(begins.stream().anyMatch(begin -> begin.task().equals("Connect Scan")));
        assertTrue(begins.stream().anyMatch(begin -> begin.task().equals("Service scan")));
        assertTrue(ends.stream().anyMatch(end -> "2016 total ports".equals(end.extraInfo())));

        List<NmapEvent.TaskProgress> progress = parsed.of(NmapEvent.TaskProgress.class);
        assertTrue(progress.size() >= 5);
        for (NmapEvent.TaskProgress step : progress) {
            assertTrue(step.percent() >= 0 && step.percent() <= 100);
            assertNotNull(step.time());
        }
        assertTrue(progress.stream().anyMatch(step -> step.remainingSeconds() >= 0));

        Host host = parsed.one(NmapEvent.HostResult.class).host();
        PortResult ssh = port(host, 2222);
        assertEquals("ssh", ssh.service().name());
        assertEquals("OpenSSH", ssh.service().product());
        assertEquals("9.6p1 Ubuntu 3ubuntu13.5", ssh.service().version());
        assertEquals("Ubuntu Linux; protocol 2.0", ssh.service().extraInfo());
        assertEquals("Linux", ssh.service().attributes().get("ostype"));
        assertEquals("cpe:/a:openbsd:openssh:9.6p1 cpe:/o:linux:linux_kernel", ssh.service().attributes().get("cpe"));
        assertEquals("OpenSSH 9.6p1 Ubuntu 3ubuntu13.5", ssh.service().describe());

        assertEquals("vsftpd", port(host, 2121).service().product());
        assertEquals("3.0.5", port(host, 2121).service().version());
        assertEquals("mail.spike.test", port(host, 2525).service().attributes().get("hostname"),
                "a leading blank of the attribute is trimmed");
        assertEquals("ssl", port(host, 8443).service().attributes().get("tunnel"));
        assertEquals("true", port(host, 8443).service().attributes().get("unrecognised"),
                "a service fingerprint is flagged, its content dropped");
        for (PortResult result : host.ports()) {
            if (result.service() != null) {
                result.service().attributes().values()
                        .forEach(value -> assertFalse(value.contains("SF-Port"), "raw fingerprints are not kept"));
            }
        }
    }

    @Test
    void osDetection() {
        Host host = sample("nmap-sT-O-localhost.xml").one(NmapEvent.HostResult.class).host();
        assertFalse(host.osGuesses().isEmpty());
        assertEquals("Windows", host.osGuesses().getFirst().family());
        assertEquals("nmap", host.osGuesses().getFirst().source());
        assertTrue(host.osGuesses().getFirst().detail().startsWith("Microsoft Windows"));
        assertTrue(host.osGuesses().getFirst().confidence() >= 90);
        assertTrue(host.osGuesses().size() <= 10);
        assertTrue(host.osGuesses().getFirst().evidence().getFirst().contains("accuracy"));
    }

    @Test
    void synScanReportsResetAndUdpScanReportsOpenFiltered() {
        Host syn = sample("nmap-sS-localhost.xml").one(NmapEvent.HostResult.class).host();
        assertEquals(PortState.CLOSED, port(syn, 9).state());
        assertEquals("reset", port(syn, 9).reason());
        Host udp = sample("nmap-sU-localhost.xml").one(NmapEvent.HostResult.class).host();
        assertEquals(TransportProtocol.UDP, port(udp, 137).protocol());
        assertEquals(PortState.OPEN_FILTERED, port(udp, 137).state());
    }

    @Test
    void ipv6Host() {
        Host host = sample("nmap-sT-ipv6-localhost.xml").one(NmapEvent.HostResult.class).host();
        assertEquals("::1", host.address());
        assertEquals("ipv6", host.addressType());
        assertEquals(PortState.CLOSED, port(host, 9).state());
        assertEquals("conn-refused", port(host, 9).reason());
    }

    @Test
    void errorRun() {
        Parsed parsed = sample("nmap-error-traceroute-unprivileged.xml");
        NmapEvent.RunFinished finished = parsed.one(NmapEvent.RunFinished.class);
        assertEquals("error", finished.exit());
        assertTrue(finished.failed());
        assertEquals("Traceroute requires Npcap, which was not detected.", finished.errorMessage());
        assertTrue(parsed.of(NmapEvent.HostResult.class).isEmpty());
    }

    @Test
    void syntheticLanRunWithMacVendorHostHintsAndDownHosts() {
        Parsed parsed = parse(Fixtures.stream("fixtures/nmap-lan-SYNTHETIC.xml"));
        assertTrue(parsed.complete());
        List<NmapEvent.HostHint> hints = parsed.of(NmapEvent.HostHint.class);
        assertEquals(2, hints.size());
        assertEquals("192.0.2.1", hints.get(0).host().address());
        assertEquals("02:00:5E:10:00:01", hints.get(0).host().mac());
        assertEquals("Example Networks", hints.get(0).host().vendor());
        assertEquals("02:00:5E:10:00:05", hints.get(1).host().mac(), "the MAC is upper-cased");
        assertNull(hints.get(1).host().vendor());
        assertEquals(NOW, hints.get(0).host().seenAt(), "a hint carries no time of its own");

        List<NmapEvent.HostResult> hosts = parsed.of(NmapEvent.HostResult.class);
        assertEquals(3, hosts.size());
        assertEquals(Host.Status.DOWN, hosts.get(0).host().status());

        Host router = hosts.get(1).host();
        assertEquals(Instant.ofEpochSecond(1790680009), router.seenAt());
        assertEquals(List.of("router.example", "gw.example"), router.hostnames());
        assertEquals("arp-response", router.statusReason());
        assertEquals(1250, router.rttMicros());
        assertEquals(List.of(new PortGroup(TransportProtocol.TCP, PortState.FILTERED, 990, "no-response"),
                new PortGroup(TransportProtocol.TCP, PortState.FILTERED, 7, "admin-prohibited")), router.otherPorts());
        assertEquals("Router & Gateway", port(router, 80).service().attributes().get("script.http-title"));
        assertEquals("broadband router", port(router, 80).service().attributes().get("devicetype"));
        assertEquals("cpe:/a:thekelleys:dnsmasq:2.90", port(router, 53).service().attributes().get("cpe"));
        assertEquals(PortState.OPEN_FILTERED, port(router, 161).state());
        assertEquals(TransportProtocol.UDP, port(router, 161).protocol());
        assertEquals(2, router.osGuesses().size());
        assertEquals("Linux", router.osGuesses().getFirst().family());
        assertEquals("Linux 5.0 - 5.14", router.osGuesses().getFirst().detail());
        assertEquals(96, router.osGuesses().getFirst().confidence());
        assertTrue(router.osGuesses().getFirst().evidence().contains("cpe:/o:linux:linux_kernel:5"));

        int firstHost = parsed.events().indexOf(hosts.get(0));
        assertTrue(parsed.events().indexOf(hints.get(1)) < firstHost, "document order is kept");
        NmapEvent.RunFinished finished = parsed.one(NmapEvent.RunFinished.class);
        assertEquals(2, finished.hostsUp());
        assertEquals(4, finished.hostsDown());
    }

    @Test
    void truncatedDocumentKeepsWhatWasCompleteAndReportsTruncation() {
        String xml = Fixtures.utf8("nmap/nmap-sT-sV-v-listeners-localhost.xml");
        Parsed parsed = parse(xml.substring(0, xml.indexOf("portid=\"2525\"")));
        assertFalse(parsed.complete());
        assertEquals(1, parsed.of(NmapEvent.RunStarted.class).size());
        assertFalse(parsed.of(NmapEvent.TaskProgress.class).isEmpty());
        assertTrue(parsed.of(NmapEvent.HostResult.class).isEmpty(), "a half-written host is not delivered");
        assertTrue(assertInstanceOf(NmapEvent.Truncated.class, parsed.events().getLast()).sawRunStart());

        parsed = parse(xml.substring(0, xml.indexOf("<host ")));
        assertFalse(parsed.complete());
        assertInstanceOf(NmapEvent.Truncated.class, parsed.events().getLast());
    }

    @Test
    void emptyStreamIsReportedAsTruncatedWithoutRunStart() {
        Parsed parsed = parse("");
        assertFalse(parsed.complete());
        assertEquals(1, parsed.events().size());
        assertFalse(assertInstanceOf(NmapEvent.Truncated.class, parsed.events().getFirst()).sawRunStart());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Starting Nmap 7.991 ( https://nmap.org )\nNmap done", "<nmaprun><host><", "\u0000\u0001\u0002",
            "<nmaprun></wrong>", "<?xml version=\"1.0\"?><nmaprun><host><address addr=\"1\" addrtype=\"ipv4\"/>"})
    void garbageDoesNotThrow(String text) {
        Parsed parsed = parse(text);
        assertFalse(parsed.complete());
        assertInstanceOf(NmapEvent.Truncated.class, parsed.events().getLast());
    }

    @Test
    void hostsWithoutAUsableAddressAreDropped() {
        Parsed parsed = parse("<nmaprun><host><status state=\"up\" reason=\"x\"/><address addr=\"not-an-address\""
                + " addrtype=\"ipv4\"/></host></nmaprun>");
        assertTrue(parsed.complete());
        assertTrue(parsed.of(NmapEvent.HostResult.class).isEmpty());
    }

    @Test
    void externalEntitiesAndDoctypeDeclarationsAreNotProcessed() {
        String evil = "<?xml version=\"1.0\"?>\n<!DOCTYPE nmaprun [ <!ENTITY xxe SYSTEM \"file:///C:/Windows/win.ini\">"
                + " <!ENTITY big \"aaaaaaaaaa\"> ]>\n"
                + "<nmaprun scanner=\"nmap\" version=\"7.991\" xmloutputversion=\"1.05\" args=\"x\" start=\"1\">"
                + "<host><status state=\"up\" reason=\"r\"/><address addr=\"192.0.2.9\" addrtype=\"ipv4\"/>"
                + "<hostnames><hostname name=\"&xxe;\" type=\"PTR\"/><hostname name=\"&big;\" type=\"PTR\"/>"
                + "</hostnames></host></nmaprun>";
        Parsed parsed = parse(evil);
        for (NmapEvent.HostResult result : parsed.of(NmapEvent.HostResult.class)) {
            for (String name : result.host().hostnames()) {
                String lower = name.toLowerCase(Locale.ROOT);
                assertFalse(lower.contains("fonts") || lower.contains("extensions") || lower.contains("16-bit"),
                        "file content must never appear: " + name);
                assertFalse(name.contains("aaaaaaaaaa"), "entities are not expanded: " + name);
            }
        }
    }

    @Test
    void hugeAttributesAreCut() {
        String xml = "<nmaprun><host><status state=\"up\" reason=\"r\"/><address addr=\"192.0.2.9\" addrtype=\"ipv4\"/>"
                + "<ports><port protocol=\"tcp\" portid=\"80\"><state state=\"open\" reason=\"syn-ack\"/>"
                + "<service name=\"http\" product=\"" + "p".repeat(100_000) + "\" method=\"probed\" conf=\"10\"/>"
                + "<script id=\"s\" output=\"" + "o".repeat(100_000) + "\"/></port></ports></host></nmaprun>";
        Host host = parse(xml).one(NmapEvent.HostResult.class).host();
        assertTrue(host.ports().getFirst().service().product().length() <= 8_000);
        assertTrue(host.ports().getFirst().service().attributes().get("script.s").length() <= 4_001);
    }

    @Test
    void eventsAreDeliveredWhileTheWriterIsStillWriting() throws Exception {
        String xml = Fixtures.utf8("nmap/nmap-sT-sV-v-listeners-localhost.xml");
        int hostAt = xml.indexOf("<host ");
        PipedOutputStream out = new PipedOutputStream();
        PipedInputStream in = new PipedInputStream(out, 64 * 1024);
        List<NmapEvent> events = new CopyOnWriteArrayList<>();
        Thread reader = Thread.ofVirtual().start(() -> PARSER.parse(in, events::add));

        out.write(xml.substring(0, hostAt).getBytes(StandardCharsets.UTF_8));
        out.flush();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (events.stream().noneMatch(e -> e instanceof NmapEvent.TaskEnd end && end.task().equals("Service scan"))
                && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(events.stream().anyMatch(e -> e instanceof NmapEvent.TaskEnd end && end.task().equals("Service scan")),
                "events so far: " + events.size());
        assertTrue(events.stream().noneMatch(e -> e instanceof NmapEvent.HostResult));
        assertTrue(reader.isAlive(), "the document is unfinished, yet everything written so far was delivered");

        out.write(xml.substring(hostAt).getBytes(StandardCharsets.UTF_8));
        out.close();
        reader.join(5000);
        assertFalse(reader.isAlive());
        assertEquals(1, events.stream().filter(e -> e instanceof NmapEvent.HostResult).count());
        assertInstanceOf(NmapEvent.RunFinished.class, events.getLast());
    }
}
