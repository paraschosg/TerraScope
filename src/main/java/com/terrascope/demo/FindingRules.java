package com.terrascope.demo;

import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.scan.TlsInfo;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Derives findings from what a scan observed: open ports, banners and certificates. Nothing here
 * tries a password or sends anything. Stateless.
 */
final class FindingRules {

    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private static final Comparator<Finding> MOST_SEVERE_FIRST = Comparator
            .comparing(Finding::severity).reversed()
            .thenComparing(finding -> sortKey(finding.hostAddress()))
            .thenComparing(finding -> finding.port() == null ? 0 : finding.port())
            .thenComparing(Finding::code);

    /** Ports whose number alone says what listens there, for scans without service detection. */
    private static final Set<Integer> TELLING_PORTS = Set.of(21, 23, 445, 554, 1883, 3389, 9100);

    private FindingRules() {
    }

    /** Findings for the hosts of one scan, most severe first. */
    static List<Finding> findings(List<Host> hosts) {
        List<Finding> findings = new ArrayList<>();
        for (Host host : hosts) {
            if (host.status() != Host.Status.UP) {
                continue;
            }
            List<PortResult> open = host.openPorts();
            for (PortResult port : open) {
                portFindings(host, port, open, findings);
            }
            if (open.size() >= 8) {
                findings.add(new Finding(Severity.INFO, "many-services", "Many services are reachable",
                        name(host) + " answers on " + open.size() + " ports. Every open port is something that needs "
                                + "to be kept up to date.",
                        host.address(), null,
                        "Switch off the services you do not use in the device's settings."));
            }
        }
        findings.sort(MOST_SEVERE_FIRST);
        return findings;
    }

    static Comparator<Finding> mostSevereFirst() {
        return MOST_SEVERE_FIRST;
    }

    private static void portFindings(Host host, PortResult port, List<PortResult> open, List<Finding> findings) {
        ServiceInfo service = port.service();
        String name = "unknown";
        if (service != null) {
            name = service.name();
        } else if (TELLING_PORTS.contains(port.port())) {
            name = ServiceCatalog.tcpNameOrUnknown(port.port());
        }
        String where = name(host) + ", port " + port.port();
        switch (name) {
            case "telnet" -> findings.add(finding(Severity.HIGH, "telnet-open", "Telnet is open", host, port,
                    where + " accepts Telnet connections. Telnet sends passwords and everything typed as plain text.",
                    "Turn Telnet off in the device's settings or update its firmware. Use SSH or the web page instead."));
            case "ftp" -> findings.add(finding(Severity.MEDIUM, "ftp-open", "FTP is open", host, port,
                    where + " accepts FTP connections. FTP sends passwords and files without encryption.",
                    "Turn FTP off and use SFTP or the device's file sharing over SMB instead."));
            case "ms-wbt-server" -> findings.add(finding(Severity.MEDIUM, "rdp-open", "Remote Desktop is reachable",
                    host, port,
                    where + " accepts Remote Desktop connections from the network.",
                    "Keep Remote Desktop off unless you use it, and allow it only with Network Level Authentication."));
            case "mqtt" -> findings.add(finding(Severity.MEDIUM, "mqtt-plain", "MQTT broker without encryption",
                    host, port,
                    where + " runs an MQTT broker that talks without TLS. Smart-home messages can be read on the network.",
                    "Require a user name and password in the broker's settings, and use port 8883 with TLS."));
            case "rtsp" -> {
                if (port.port() == 554 || port.port() == 8554) {
                    findings.add(finding(Severity.LOW, "rtsp-open", "Camera stream is reachable", host, port,
                            where + " offers a video stream to every device on the network.",
                            "Set a strong password for the stream in the camera's settings."));
                }
            }
            case "upnp" -> findings.add(finding(Severity.LOW, "upnp-open", "UPnP is reachable", host, port,
                    where + " answers UPnP requests. Programs on the network can use it to open ports on their own.",
                    "Switch UPnP off in the device's settings unless a game or app needs it."));
            case "jetdirect" -> findings.add(finding(Severity.INFO, "raw-printing", "Raw printing port is open",
                    host, port,
                    where + " prints whatever is sent to it, without asking who sends it.",
                    "Nothing to do on a home network. On a shared network, limit printing to IPP on port 631."));
            case "microsoft-ds" -> findings.add(finding(Severity.INFO, "file-sharing", "File sharing is on",
                    host, port,
                    where + " offers Windows file sharing (SMB).",
                    "Check that shared folders ask for a password."));
            default -> {
            }
        }
        if (service == null) {
            return;
        }
        if (service.product() != null && service.product().startsWith("Dropbear") && olderThan(service.version(), 2020)) {
            findings.add(finding(Severity.LOW, "ssh-outdated", "SSH server is out of date", host, port,
                    where + " runs " + service.describe() + ", released in " + service.version().substring(0, 4) + ".",
                    "Install the latest firmware for this device."));
        }
        if (port.port() == 9999 && host.vendor() != null && host.vendor().startsWith("TP-Link")) {
            findings.add(finding(Severity.LOW, "plug-control-open", "Smart plug can be switched by anyone", host, port,
                    where + " is the control port of TP-Link smart plugs. It does not ask for a password.",
                    "Keep the plug on a network only you use, or update it to firmware that needs the Kasa account."));
        }
        if (service.name().equals("http") && hasLoginPage(service) && open.stream().noneMatch(FindingRules::secureWeb)) {
            findings.add(finding(Severity.LOW, "web-login-plain", "Sign-in page without encryption", host, port,
                    where + " shows a sign-in page over plain HTTP. The password travels unprotected.",
                    "Switch on HTTPS in the device's settings if it offers it, and sign in only from your own network."));
        }
        TlsInfo tls = service.tls();
        if (tls != null) {
            certificateFindings(host, port, tls, where, findings);
        }
    }

    private static void certificateFindings(Host host, PortResult port, TlsInfo tls, String where,
                                            List<Finding> findings) {
        if (tls.expired()) {
            findings.add(finding(Severity.MEDIUM, "tls-expired", "Certificate has expired", host, port,
                    where + " presents a certificate that expired on " + DAY.format(tls.notAfter())
                            + ". Browsers will warn before opening this page.",
                    "Renew the certificate in the device's settings, or install its latest firmware."));
        }
        if (tls.selfSigned()) {
            findings.add(finding(Severity.LOW, "tls-self-signed", "Certificate is self-signed", host, port,
                    where + " presents a certificate it issued to itself (" + tls.subject()
                            + "). Nobody vouches that you are talking to the right device.",
                    "Usual for routers and printers at home. Accept it only on your own network."));
        }
        if (tls.protocol().equals("TLSv1") || tls.protocol().equals("TLSv1.1")) {
            findings.add(finding(Severity.MEDIUM, "tls-old-version", "Outdated TLS version", host, port,
                    where + " only offers " + tls.protocol() + ", which current browsers refuse.",
                    "Install the latest firmware; if there is none, reach the device only from your own network."));
        }
    }

    private static Finding finding(Severity severity, String code, String title, Host host, PortResult port,
                                   String detail, String advice) {
        return new Finding(severity, code, title, detail, host.address(), port.port(), advice);
    }

    private static boolean secureWeb(PortResult port) {
        return port.service() != null && port.service().name().equals("https");
    }

    private static boolean hasLoginPage(ServiceInfo service) {
        String title = service.attributes().get("http.title");
        if (title == null) {
            return false;
        }
        String lower = title.toLowerCase(Locale.ROOT);
        return lower.contains("login") || lower.contains("sign in") || lower.contains("setup");
    }

    private static boolean olderThan(String version, int year) {
        if (version == null || version.length() < 4) {
            return false;
        }
        try {
            return Integer.parseInt(version.substring(0, 4)) < year;
        } catch (NumberFormatException notAYear) {
            return false;
        }
    }

    private static String name(Host host) {
        return host.hostnames().isEmpty() ? host.address() : host.displayName() + " (" + host.address() + ")";
    }

    private static String sortKey(String address) {
        long value = Ipv4.tryParse(address);
        return value < 0 ? "~" + address : String.format(Locale.ROOT, "%010d", value);
    }
}
