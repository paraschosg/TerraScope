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
import com.terrascope.scan.spec.Addresses;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Turns what a scan observed into findings. Pure functions.
 *
 * <p>Every rule looks only at what was seen: a port that accepted a connection, a greeting, a
 * certificate. Nothing is derived from trying to log in or from guessing a vulnerability by
 * version number. Where a service did not identify itself and the rule rests on the port number,
 * the finding says so.
 */
public final class FindingRules {

    /** A certificate that expires within this time is reported. */
    public static final Duration EXPIRY_WARNING = Duration.ofDays(30);
    /** A device with at least this many open ports is reported. */
    public static final int MANY_OPEN_PORTS = 20;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC);
    /** Detection methods after which the service name is what the service said, not what its port suggests. */
    private static final Set<String> IDENTIFYING_METHODS =
            Set.of("banner", "http", "tls+http", "tls+banner", "nmap-probed");
    private static final Set<String> OUTDATED_TLS = Set.of("SSLv3", "TLSv1", "TLSv1.1");

    /** A service a rule looks for, by the names it identifies itself with and the ports it usually has. */
    private record Wanted(String label, Set<String> names, Set<Integer> usualPorts) {
    }

    private static final Wanted TELNET = new Wanted("Telnet", Set.of("telnet"), Set.of(23));
    private static final Wanted FTP = new Wanted("FTP", Set.of("ftp"), Set.of(21));
    private static final Wanted SMB = new Wanted("Windows file sharing",
            Set.of("microsoft-ds", "netbios-ssn"), Set.of(139, 445));
    private static final Wanted RDP = new Wanted("Remote Desktop", Set.of("ms-wbt-server", "rdp"), Set.of(3389));
    private static final Wanted VNC = new Wanted("VNC", Set.of("vnc"), Set.of(5900, 5901, 5902, 5903));
    private static final Wanted PRINTER = new Wanted("Raw printing", Set.of("jetdirect"), Set.of(9100));
    private static final List<Wanted> DATABASES = List.of(
            new Wanted("MySQL", Set.of("mysql"), Set.of(3306)),
            new Wanted("PostgreSQL", Set.of("postgresql"), Set.of(5432)),
            new Wanted("Microsoft SQL Server", Set.of("ms-sql-s"), Set.of(1433)),
            new Wanted("MongoDB", Set.of("mongodb", "mongod"), Set.of(27017)),
            new Wanted("Redis", Set.of("redis"), Set.of(6379)));

    /**
     * Words in a host name that mark a router or mesh Wi-Fi system: TP-Link Deco and Archer,
     * Netgear Orbi and Nighthawk, eero, Linksys Velop, AVM Fritz!Box, ASUS, Google and Nest Wifi,
     * AmpliFi, Apple AirPort.
     */
    private static final List<String> ROUTER_NAMES = List.of("deco", "orbi", "eero", "velop", "fritz", "archer",
            "nighthawk", "zenwifi", "rt-ax", "rt-ac", "gt-ax", "googlewifi", "google-wifi", "nestwifi", "nest-wifi",
            "amplifi", "airport", "mesh", "router");

    private FindingRules() {
    }

    /**
     * @param now decides whether a certificate has expired or is about to
     * @return most serious first, then by host and port
     */
    public static List<Finding> evaluate(List<Host> hosts, Instant now) {
        List<Finding> findings = new ArrayList<>();
        for (Host host : hosts) {
            List<PortResult> open = host.openPorts();
            for (PortResult port : open) {
                if (port.protocol() == TransportProtocol.TCP) {
                    checkTcpPort(host, port, now, findings);
                }
                checkUpnp(host, port, findings);
            }
            checkFileSharing(host, open, findings);
            checkRouterBehindRouter(host, findings);
            if (open.size() >= MANY_OPEN_PORTS) {
                findings.add(new Finding(Severity.LOW, "many-open-ports", "Many ports are open",
                        open.size() + " ports accepted a connection on this device.", host.address(), null,
                        "Every open port is a service someone could attack. Turn off the services you do not use."));
            }
        }
        findings.sort(Comparator.comparing(Finding::severity).reversed()
                .thenComparing(Finding::hostAddress, Addresses.BY_VALUE)
                .thenComparing(finding -> finding.port() == null ? 0 : finding.port()));
        return findings;
    }

    private static void checkTcpPort(Host host, PortResult port, Instant now, List<Finding> findings) {
        if (matches(port, TELNET)) {
            findings.add(onPort(Severity.HIGH, "telnet-open", "Telnet is open", host, port, seen(port, TELNET),
                    "Telnet sends passwords unencrypted. Switch it off on the device and use SSH if it offers it."));
        }
        if (matches(port, FTP)) {
            findings.add(onPort(Severity.MEDIUM, "ftp-open", "FTP is open", host, port, seen(port, FTP),
                    "FTP sends passwords and files unencrypted. Turn it off, or use SFTP or FTPS if the device"
                            + " offers them."));
        }
        if (matches(port, RDP)) {
            findings.add(onPort(Severity.MEDIUM, "rdp-open", "Remote Desktop is open", host, port, seen(port, RDP),
                    "Keep Remote Desktop only if you use it, with a strong password, and never forward it to the"
                            + " internet."));
        }
        if (matches(port, VNC)) {
            findings.add(onPort(Severity.MEDIUM, "vnc-open", "VNC is open", host, port, seen(port, VNC),
                    "VNC protects sessions weakly. Turn it off when it is not needed, or reach it through a VPN or"
                            + " an SSH tunnel."));
        }
        if (matches(port, PRINTER)) {
            findings.add(onPort(Severity.LOW, "printer-raw-port", "Raw printing port is open", host, port,
                    seen(port, PRINTER),
                    "Anyone on the network can send print jobs to it. That is normal for a printer; turn raw"
                            + " printing off in its settings if you want to control who prints."));
        }
        for (Wanted database : DATABASES) {
            if (matches(port, database)) {
                findings.add(onPort(Severity.MEDIUM, "database-open",
                        database.label() + " is reachable from the network", host, port, seen(port, database),
                        "A database should only listen where its applications run. Bind it to 127.0.0.1 or limit"
                                + " it with the firewall, unless other devices need it."));
            }
        }
        checkPlainHttpOnGateway(host, port, findings);
        checkHttpLoginInClear(host, port, findings);
        checkSsh(host, port, findings);
        checkTls(host, port, now, findings);
    }

    /** One finding per device, on 445 when it is open, else on 139. */
    private static void checkFileSharing(Host host, List<PortResult> open, List<Finding> findings) {
        List<PortResult> sharing = open.stream()
                .filter(port -> port.protocol() == TransportProtocol.TCP && matches(port, SMB))
                .sorted(Comparator.comparingInt(PortResult::port).reversed())
                .toList();
        if (sharing.isEmpty()) {
            return;
        }
        String ports = String.join(" and ", sharing.reversed().stream().map(PortResult::label).toList());
        findings.add(new Finding(Severity.MEDIUM, "smb-exposed", "File sharing is reachable",
                ports + (sharing.size() == 1 ? " is" : " are") + " open: Windows file sharing (SMB, NetBIOS).",
                host.address(), sharing.getFirst().port(),
                "Fine for a computer or NAS you share files from. Turn file sharing off where you do not use it,"
                        + " and never forward these ports to the internet."));
    }

    private static void checkUpnp(Host host, PortResult port, List<Finding> findings) {
        ServiceInfo service = port.service();
        if (service == null) {
            return;
        }
        String server = service.attributes().getOrDefault(HttpParser.SERVER, "");
        boolean announcedInHttp = server.toLowerCase(Locale.ROOT).contains("upnp");
        boolean identified = identified(service) && Set.of("upnp", "ssdp").contains(service.name());
        if (announcedInHttp || identified) {
            String detail = announcedInHttp
                    ? port.label() + " answered as a UPnP service (\"" + server + "\")."
                    : port.label() + " was identified as " + service.name() + ".";
            findings.add(onPort(Severity.LOW, "upnp-exposed", "UPnP is active", host, port, detail,
                    "UPnP lets programs open ports on a router without asking. Turn it off in the device's"
                            + " settings unless something you use depends on it."));
        }
    }

    /**
     * A router or mesh system that is not this network's gateway usually runs a network of its
     * own behind it (router mode, with NAT): the devices joined to it cannot be seen from here.
     */
    private static void checkRouterBehindRouter(Host host, List<Finding> findings) {
        if (host.gateway()) {
            return;
        }
        String name = host.hostnames().stream()
                .filter(n -> ROUTER_NAMES.stream().anyMatch(n.toLowerCase(Locale.ROOT)::contains))
                .findFirst().orElse(null);
        if (name == null) {
            return;
        }
        findings.add(new Finding(Severity.INFO, "router-behind-router", "May be running its own network",
                "\"" + name + "\" looks like a router or mesh Wi-Fi system, but it is not this network's gateway."
                        + " In router mode it hands out addresses of its own (often 192.168.68.x or 192.168.0.x),"
                        + " and the devices joined to it are hidden from this scan.",
                host.address(), null,
                "To see every device in one place, switch it to access point (bridge) mode in its app. Or join"
                        + " its Wi-Fi with this computer and scan the network it gives you."));
    }

    private static void checkPlainHttpOnGateway(Host host, PortResult port, List<Finding> findings) {
        ServiceInfo service = port.service();
        if (!host.gateway() || service == null || !identified(service) || !"http".equals(service.name())) {
            return;
        }
        String location = service.attributes().getOrDefault(HttpParser.LOCATION, "");
        if (location.toLowerCase(Locale.ROOT).startsWith("https://")) {
            return;
        }
        String status = service.attributes().get(HttpParser.STATUS);
        String title = service.attributes().get(HttpParser.TITLE);
        String detail = port.label() + " on your router answered in plain HTTP"
                + (status == null ? "" : " (status " + status + ")")
                + (title == null || title.isBlank() ? "." : ", page \"" + title + "\".");
        findings.add(onPort(Severity.MEDIUM, "gateway-admin-http", "The router's web page is not encrypted", host,
                port, detail,
                "A password typed into it crosses the network unencrypted. Use the router's HTTPS address if it"
                        + " has one, and sign in only from a connection you trust."));
    }

    /**
     * A device that challenges for a password on an unencrypted page: the credentials cross the
     * network readable. HTTP Basic puts them in (only Base64-wrapped) clear; Digest hides the
     * password but still travels without encryption. Only plain HTTP, never over TLS.
     */
    private static void checkHttpLoginInClear(Host host, PortResult port, List<Finding> findings) {
        ServiceInfo service = port.service();
        if (service == null || !"http".equals(service.name())) {
            return;
        }
        String challenge = service.attributes().get(HttpParser.AUTH);
        if (challenge == null || challenge.isBlank()) {
            return;
        }
        String scheme = challenge.split("\s+", 2)[0].toLowerCase(Locale.ROOT);
        boolean basic = scheme.equals("basic");
        if (!basic && !scheme.equals("digest")) {
            return;
        }
        String where = host.gateway() ? "your router" : "this device";
        findings.add(onPort(basic ? Severity.HIGH : Severity.MEDIUM,
                basic ? "http-basic-plain" : "http-digest-plain",
                "A password is asked for over an unencrypted page", host, port,
                port.label() + " on " + where + " asked for a sign-in (" + (basic ? "HTTP Basic" : "HTTP Digest")
                        + ") on a plain HTTP connection"
                        + (basic ? ". Basic sends the name and password in clear, only wrapped in Base64." : "."),
                "Sign in only over HTTPS. Use the device's encrypted address if it has one, or reach it through a"
                        + " VPN; anyone watching the network can read a password typed into a plain HTTP page."));
    }

    private static void checkSsh(Host host, PortResult port, List<Finding> findings) {
        ServiceInfo service = port.service();
        String protocol = service == null ? null : service.attributes().get(BannerParser.SSH_PROTOCOL);
        if (protocol == null || !protocol.startsWith("1.")) {
            return;
        }
        boolean alsoVersion2 = protocol.equals("1.99");
        findings.add(onPort(alsoVersion2 ? Severity.MEDIUM : Severity.HIGH, "ssh-protocol-1",
                "SSH protocol 1 is offered", host, port,
                port.label() + " greeted with \"" + service.banner() + "\": "
                        + (alsoVersion2 ? "it accepts protocol 1 as well as 2." : "it only speaks protocol 1."),
                "SSH protocol 1 can be broken. Update the device and allow protocol 2 only."));
    }

    private static void checkTls(Host host, PortResult port, Instant now, List<Finding> findings) {
        ServiceInfo service = port.service();
        if (service == null) {
            return;
        }
        TlsInfo tls = service.tls();
        if (tls != null && tls.notAfter() != null) {
            String subject = tls.subject() == null ? "" : " (" + tls.subject() + ")";
            if (now.isAfter(tls.notAfter())) {
                findings.add(onPort(Severity.HIGH, "tls-expired", "TLS certificate has expired", host, port,
                        "The certificate of " + port.label() + subject + " expired on " + DAY.format(tls.notAfter())
                                + ".",
                        "Renew the certificate on the device. Until then browsers warn and the connection cannot"
                                + " be trusted."));
            } else if (now.plus(EXPIRY_WARNING).isAfter(tls.notAfter())) {
                long days = Duration.between(now, tls.notAfter()).toDays();
                findings.add(onPort(Severity.LOW, "tls-expiring", "TLS certificate expires soon", host, port,
                        "The certificate of " + port.label() + subject + " expires on " + DAY.format(tls.notAfter())
                                + ", in " + (days == 1 ? "1 day" : days + " days") + ".",
                        "Renew the certificate before that day."));
            }
        }
        if (tls != null && tls.selfSigned()) {
            findings.add(onPort(Severity.LOW, "tls-self-signed", "TLS certificate is self-signed", host, port,
                    "The certificate of " + port.label() + " was issued by the device itself"
                            + (tls.subject() == null ? "." : " (" + tls.subject() + ")."),
                    "Usual for home devices, but nobody vouches for it. Compare its fingerprint with the one the"
                            + " device shows before you trust it."));
        }
        List<String> outdated = outdatedVersions(service);
        if (!outdated.isEmpty()) {
            findings.add(onPort(Severity.MEDIUM, "tls-weak-protocol", "Outdated TLS version is accepted", host, port,
                    port.label() + " agreed to " + String.join(", ", outdated) + ".",
                    "These versions can be broken. Update the device or switch them off in its settings; TLS 1.2"
                            + " and newer are safe."));
        }
        String failure = service.attributes().get(ServiceProber.TLS_FAILURE);
        if (failure != null && outdated.isEmpty()) {
            findings.add(onPort(Severity.INFO, "tls-handshake-failed", "TLS handshake failed", host, port,
                    port.label() + " speaks TLS, but the handshake failed: " + failure,
                    "The certificate could not be read. The device may only offer encryption that is no longer"
                            + " considered safe."));
        }
    }

    private static List<String> outdatedVersions(ServiceInfo service) {
        List<String> versions = new ArrayList<>();
        String accepted = service.attributes().get(ServiceProber.LEGACY_TLS);
        if (accepted != null) {
            for (String version : accepted.split(",")) {
                if (OUTDATED_TLS.contains(version.trim())) {
                    versions.add(version.trim());
                }
            }
        }
        TlsInfo tls = service.tls();
        if (tls != null && OUTDATED_TLS.contains(tls.protocol()) && !versions.contains(tls.protocol())) {
            versions.addFirst(tls.protocol());
        }
        return versions;
    }

    /**
     * True when the port identified itself as the wanted service, or when it did not identify
     * itself at all and is one of the service's usual ports. A port that identified itself as
     * something else never matches.
     */
    private static boolean matches(PortResult port, Wanted wanted) {
        if (port.state() != PortState.OPEN) {
            return false;
        }
        ServiceInfo service = port.service();
        if (service != null && identified(service)) {
            return wanted.names().contains(service.name());
        }
        return wanted.usualPorts().contains(port.port());
    }

    private static boolean identified(ServiceInfo service) {
        return IDENTIFYING_METHODS.contains(service.method()) && service.confidence() >= 6
                && !"unknown".equals(service.name());
    }

    private static String seen(PortResult port, Wanted wanted) {
        ServiceInfo service = port.service();
        if (service != null && identified(service)) {
            String how = service.banner() == null || service.banner().isBlank()
                    ? "" : " (\"" + service.banner() + "\")";
            return port.label() + " is open and identified itself as " + wanted.label() + how + ".";
        }
        return port.label() + " is open. It did not identify itself; this is the usual port of " + wanted.label()
                + ".";
    }

    private static Finding onPort(Severity severity, String code, String title, Host host, PortResult port,
                                  String detail, String advice) {
        return new Finding(severity, code, title, detail, host.address(), port.port(), advice);
    }
}
