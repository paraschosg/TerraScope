package com.terrascope.scan.findings;

import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.scan.TlsInfo;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.probe.BannerParser;
import com.terrascope.scan.probe.HttpParser;
import com.terrascope.scan.probe.ServiceProber;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FindingRulesTest {

    private static final Instant NOW = Instant.parse("2026-09-30T12:00:00Z");

    private static Host host(boolean gateway, PortResult... ports) {
        return new Host("192.168.1.1", "ipv4", null, null, List.of(), Host.Status.UP, "echo-reply", -1,
                List.of(ports), List.of(), List.of(), gateway, "java", NOW);
    }

    private static Host host(PortResult... ports) {
        return host(false, ports);
    }

    private static PortResult open(int port, ServiceInfo service) {
        return new PortResult(port, TransportProtocol.TCP, PortState.OPEN, "syn-ack", 100, service);
    }

    private static PortResult state(int port, PortState state) {
        return new PortResult(port, TransportProtocol.TCP, state, "x", 100, null);
    }

    private static ServiceInfo said(String name) {
        return new ServiceInfo(name, null, null, null, name + " banner", 10, "banner", null, Map.of());
    }

    private static ServiceInfo http(Map<String, String> attributes) {
        return new ServiceInfo("http", null, null, null, "HTTP/1.1 200 OK", 10, "http", null, attributes);
    }

    private static TlsInfo tls(String protocol, Instant notAfter, boolean selfSigned) {
        return new TlsInfo(protocol, "TLS_AES_128_GCM_SHA256", "CN=device", selfSigned ? "CN=device" : "CN=ca",
                List.of(), NOW.minus(Duration.ofDays(400)), notAfter, selfSigned, NOW.isAfter(notAfter), "EC 256",
                "SHA256withECDSA", "AB", 1);
    }

    private static ServiceInfo https(TlsInfo tls, Map<String, String> attributes) {
        return new ServiceInfo("https", null, null, null, "HTTP/1.1 200 OK", 10, "tls+http", tls, attributes);
    }

    private static List<String> codes(Host... hosts) {
        return FindingRules.evaluate(List.of(hosts), NOW).stream().map(Finding::code).toList();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "23    | telnet-open    | HIGH",
            "21    | ftp-open       | MEDIUM",
            "3389  | rdp-open       | MEDIUM",
            "5900  | vnc-open       | MEDIUM",
            "3306  | database-open  | MEDIUM",
            "5432  | database-open  | MEDIUM",
            "1433  | database-open  | MEDIUM",
            "27017 | database-open  | MEDIUM",
            "6379  | database-open  | MEDIUM",
            "9100  | printer-raw-port | LOW",
            "445   | smb-exposed    | MEDIUM",
            "139   | smb-exposed    | MEDIUM"})
    void anOpenPortThatDidNotIdentifyItselfIsJudgedByItsNumber(int port, String code, Severity severity) {
        List<Finding> findings = FindingRules.evaluate(List.of(host(open(port, null))), NOW);
        assertEquals(1, findings.size(), findings.toString());
        Finding finding = findings.getFirst();
        assertEquals(code, finding.code());
        assertEquals(severity, finding.severity());
        assertEquals(port, finding.port());
        assertEquals("192.168.1.1", finding.hostAddress());
        assertFalse(finding.title().isBlank());
        assertFalse(finding.advice().isBlank());
        assertTrue(finding.detail().contains(port + "/tcp"), finding.detail());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"23", "21", "3389", "5900", "3306", "445", "9100", "80", "443"})
    void closedFilteredAndUnknownPortsNeverCount(int port) {
        for (PortState notOpen : List.of(PortState.CLOSED, PortState.FILTERED, PortState.CLOSED_FILTERED,
                PortState.OPEN_FILTERED, PortState.UNKNOWN)) {
            assertEquals(List.of(), codes(host(true, state(port, notOpen))), notOpen.toString());
        }
    }

    @Test
    void whatAServiceSaysBeatsItsPortNumber() {
        assertEquals(List.of(), codes(host(open(23, said("ssh")))), "an SSH server on 23 is not Telnet");
        assertEquals(List.of("telnet-open"), codes(host(open(2323, said("telnet")))));
        assertEquals(List.of("database-open"), codes(host(open(13306, said("mysql")))));
        assertEquals(List.of("ftp-open"), codes(host(open(2121, said("ftp")))));
        ServiceInfo guessed = new ServiceInfo("telnet", null, null, null, null, 3, "table", null, Map.of());
        assertEquals(List.of(), codes(host(open(2323, guessed))), "a name taken from a table is no observation");
    }

    @Test
    void fileSharingIsOneFindingPerDevice() {
        List<Finding> findings = FindingRules.evaluate(List.of(host(open(139, null), open(445, null))), NOW);
        assertEquals(1, findings.size());
        assertEquals(445, findings.getFirst().port());
        assertTrue(findings.getFirst().detail().contains("139/tcp and 445/tcp"), findings.getFirst().detail());
    }

    @Test
    void upnp() {
        assertEquals(List.of("upnp-exposed"),
                codes(host(open(49152, http(Map.of(HttpParser.SERVER, "Linux/3.14 UPnP/1.0 MiniUPnPd/2.1"))))));
        ServiceInfo ssdp = new ServiceInfo("ssdp", null, null, null, null, 10, "nmap-probed", null, Map.of());
        assertEquals(List.of("upnp-exposed"), codes(host(new PortResult(1900, TransportProtocol.UDP, PortState.OPEN,
                "udp-response", -1, ssdp))));
        assertEquals(List.of(), codes(host(new PortResult(1900, TransportProtocol.UDP, PortState.OPEN_FILTERED,
                "no-response", -1, ssdp))));
    }

    @Test
    void passwordAskedForOverPlainHttp() {
        PortResult basic = open(8080, http(Map.of(HttpParser.STATUS, "401",
                HttpParser.AUTH, "Basic realm=\"NETGEAR\"")));
        List<Finding> found = FindingRules.evaluate(List.of(host(false, basic)), NOW);
        assertEquals(List.of("http-basic-plain"), found.stream().map(Finding::code).toList());
        assertEquals(Severity.HIGH, found.getFirst().severity());

        PortResult digest = open(80, http(Map.of(HttpParser.STATUS, "401",
                HttpParser.AUTH, "Digest realm=\"cam\", nonce=\"abc\"")));
        List<Finding> digestFound = FindingRules.evaluate(List.of(host(false, digest)), NOW);
        assertEquals(List.of("http-digest-plain"), digestFound.stream().map(Finding::code).toList());
        assertEquals(Severity.MEDIUM, digestFound.getFirst().severity());

        TlsInfo current = tls("TLSv1.3", NOW.plus(Duration.ofDays(300)), false);
        assertEquals(List.of(), codes(host(false, open(443,
                https(current, Map.of(HttpParser.STATUS, "401", HttpParser.AUTH, "Basic realm=\"x\""))))),
                "over HTTPS the password is protected");
        assertEquals(List.of(), codes(host(false, open(80,
                http(Map.of(HttpParser.STATUS, "200", HttpParser.TITLE, "Welcome"))))),
                "a page that asks for nothing is fine");
    }

    @Test
    void plainWebAdminOnTheGateway() {
        PortResult web = open(80, http(Map.of(HttpParser.STATUS, "200", HttpParser.TITLE, "Router login")));
        List<Finding> onGateway = FindingRules.evaluate(List.of(host(true, web)), NOW);
        assertEquals(List.of("gateway-admin-http"), onGateway.stream().map(Finding::code).toList());
        assertTrue(onGateway.getFirst().detail().contains("Router login"));
        assertEquals(List.of(), codes(host(false, web)), "only the gateway's page is the router's admin page");
        assertEquals(List.of(), codes(host(true, open(80, http(Map.of(HttpParser.STATUS, "301",
                HttpParser.LOCATION, "https://192.168.1.1/"))))), "a redirect to HTTPS is fine");
        assertEquals(List.of(), codes(host(true, open(80, null))), "silence proves no web page");
    }

    @Test
    void certificates() {
        assertEquals(List.of("tls-expired"),
                codes(host(open(443, https(tls("TLSv1.3", NOW.minus(Duration.ofDays(1)), false), Map.of())))));
        List<Finding> expiring = FindingRules.evaluate(List.of(
                host(open(443, https(tls("TLSv1.3", NOW.plus(Duration.ofDays(10)), false), Map.of())))), NOW);
        assertEquals(List.of("tls-expiring"), expiring.stream().map(Finding::code).toList());
        assertTrue(expiring.getFirst().detail().contains("in 10 days"), expiring.getFirst().detail());
        assertEquals(List.of(),
                codes(host(open(443, https(tls("TLSv1.3", NOW.plus(Duration.ofDays(31)), false), Map.of())))));
        assertEquals(List.of("tls-self-signed"),
                codes(host(open(443, https(tls("TLSv1.3", NOW.plus(Duration.ofDays(300)), true), Map.of())))));
        assertEquals(List.of("tls-expired", "tls-self-signed"),
                codes(host(open(443, https(tls("TLSv1.2", NOW.minus(Duration.ofDays(3)), true), Map.of())))));
    }

    @Test
    void outdatedProtocolVersions() {
        TlsInfo current = tls("TLSv1.3", NOW.plus(Duration.ofDays(300)), false);
        List<Finding> legacy = FindingRules.evaluate(List.of(host(open(443,
                https(current, Map.of(ServiceProber.LEGACY_TLS, "TLSv1.1,TLSv1"))))), NOW);
        assertEquals(List.of("tls-weak-protocol"), legacy.stream().map(Finding::code).toList());
        assertTrue(legacy.getFirst().detail().contains("TLSv1.1, TLSv1"), legacy.getFirst().detail());
        assertEquals(List.of("tls-weak-protocol"),
                codes(host(open(443, https(tls("TLSv1", NOW.plus(Duration.ofDays(300)), false), Map.of())))));
        ServiceInfo failed = new ServiceInfo("ssl", null, null, null, null, 5, "tls", null,
                Map.of(ServiceProber.TLS_FAILURE, "No appropriate protocol"));
        assertEquals(List.of("tls-handshake-failed"), codes(host(open(8443, failed))));
        ServiceInfo failedButOld = new ServiceInfo("ssl", null, null, null, null, 5, "tls", null,
                Map.of(ServiceProber.TLS_FAILURE, "No appropriate protocol", ServiceProber.LEGACY_TLS, "SSLv3"));
        assertEquals(List.of("tls-weak-protocol"), codes(host(open(8443, failedButOld))),
                "the reason for the failure is already named");
    }

    @Test
    void sshProtocolOne() {
        ServiceInfo both = new ServiceInfo("ssh", "Cisco", "1.25", null, "SSH-1.99-Cisco-1.25", 10, "banner", null,
                Map.of(BannerParser.SSH_PROTOCOL, "1.99"));
        ServiceInfo onlyOld = new ServiceInfo("ssh", null, null, null, "SSH-1.5-x", 10, "banner", null,
                Map.of(BannerParser.SSH_PROTOCOL, "1.5"));
        ServiceInfo modern = new ServiceInfo("ssh", null, null, null, "SSH-2.0-x", 10, "banner", null,
                Map.of(BannerParser.SSH_PROTOCOL, "2.0"));
        assertEquals(Severity.MEDIUM, FindingRules.evaluate(List.of(host(open(22, both))), NOW).getFirst().severity());
        assertEquals(Severity.HIGH, FindingRules.evaluate(List.of(host(open(22, onlyOld))), NOW).getFirst().severity());
        assertEquals(List.of(), codes(host(open(22, modern))));
    }

    @Test
    void manyOpenPorts() {
        List<PortResult> twenty = new ArrayList<>();
        IntStream.range(0, FindingRules.MANY_OPEN_PORTS).forEach(i -> twenty.add(open(40_000 + i, null)));
        assertEquals(List.of("many-open-ports"), codes(host(twenty.toArray(PortResult[]::new))));
        assertEquals(List.of(), codes(host(twenty.subList(1, twenty.size()).toArray(PortResult[]::new))));
    }

    @Test
    void mostSeriousFirstThenByAddressAndPort() {
        Host second = new Host("192.168.1.10", "ipv4", null, null, List.of(), Host.Status.UP, "echo-reply", -1,
                List.of(open(21, null), open(23, null)), List.of(), List.of(), false, "java", NOW);
        Host first = new Host("192.168.1.9", "ipv4", null, null, List.of(), Host.Status.UP, "echo-reply", -1,
                List.of(open(9100, null), open(3389, null)), List.of(), List.of(), false, "java", NOW);
        List<String> order = FindingRules.evaluate(List.of(second, first), NOW).stream()
                .map(finding -> finding.severity() + " " + finding.hostAddress() + ":" + finding.port()).toList();
        assertEquals(List.of("HIGH 192.168.1.10:23", "MEDIUM 192.168.1.9:3389", "MEDIUM 192.168.1.10:21",
                "LOW 192.168.1.9:9100"), order);
    }

    @Test
    void noHostsNoFindings() {
        assertEquals(List.of(), FindingRules.evaluate(List.of(), NOW));
    }

    @Test
    void meshRouterThatIsNotTheGatewayIsReported() {
        Host deco = new Host("192.168.1.110", "ipv4", null, null, List.of("decoMeshX50-Outdoor.home"), Host.Status.UP,
                "neighbor-table", -1, List.of(), List.of(), List.of(), false, "java", NOW);
        List<Finding> findings = FindingRules.evaluate(List.of(deco), NOW);
        assertEquals(1, findings.size());
        assertEquals("router-behind-router", findings.getFirst().code());
        assertEquals(Severity.INFO, findings.getFirst().severity());

        Host gateway = new Host("192.168.1.1", "ipv4", null, null, List.of("fritz.box"), Host.Status.UP,
                "echo-reply", -1, List.of(), List.of(), List.of(), true, "java", NOW);
        Host laptop = new Host("192.168.1.201", "ipv4", null, null, List.of("jlaptop.home"), Host.Status.UP,
                "echo-reply", -1, List.of(), List.of(), List.of(), false, "java", NOW);
        assertTrue(FindingRules.evaluate(List.of(gateway, laptop), NOW).isEmpty(), "the gateway itself is expected");
    }
}
