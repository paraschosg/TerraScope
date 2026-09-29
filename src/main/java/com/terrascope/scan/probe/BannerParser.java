package com.terrascope.scan.probe;

import com.terrascope.model.scan.ServiceInfo;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises services that speak first, from the first bytes they sent. Pure functions. What is
 * not recognised is null, never a guess: the caller then tries the next probe.
 */
public final class BannerParser {

    public static final int MAX_BANNER_CHARS = 160;

    /** Attribute that carries what a service said about the operating system it runs on. */
    public static final String OS_HINT = "os.hint";
    /** Attribute with the protocol version of an SSH banner, e.g. "2.0" or "1.99". */
    public static final String SSH_PROTOCOL = "ssh.protocol";

    /** Name given to bytes that are a TLS alert: the port speaks TLS, nothing more is known. */
    static final String TLS_ALERT = "tls";

    private static final Pattern SSH = Pattern.compile("^SSH-(\\d+\\.\\d+)-([^\\s]+)(?:\\s+(.*))?$");
    private static final Pattern SOFTWARE_VERSION = Pattern.compile("^(.*?)[_-]v?(\\d[\\w.\\-+]*)$");
    private static final Pattern RFB = Pattern.compile("^RFB (\\d{3})\\.(\\d{3})$");
    private static final Pattern FTP_PRODUCT = Pattern.compile(
            "\\(?\\b(vsFTPd|ProFTPD|Pure-FTPd|FileZilla Server|Microsoft FTP Service)\\b[ /]?v?(\\d[\\w.]*)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MAIL_PRODUCT = Pattern.compile(
            "\\b(Postfix|Exim|Sendmail|Microsoft ESMTP MAIL Service|Dovecot|Courier|Cyrus|hMailServer)\\b[ /]?v?(\\d[\\w.]*)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MYSQL_VERSION = Pattern.compile("[\\w.\\-+~:]{3,60}");

    private BannerParser() {
    }

    /**
     * @param port only used to tell FTP from SMTP when a "220" greeting does not say which it is
     * @return the service, or null when the bytes are not recognised
     */
    public static ServiceInfo parse(byte[] data, int length, int port) {
        if (length <= 0) {
            return null;
        }
        ServiceInfo binary = parseBinaryGreeting(data, length);
        if (binary != null) {
            return binary;
        }
        String line = firstLine(new String(data, 0, length, StandardCharsets.ISO_8859_1));
        String banner = sanitise(data, length);
        Matcher ssh = SSH.matcher(line);
        if (ssh.matches()) {
            return ssh(ssh, banner);
        }
        Matcher rfb = RFB.matcher(line);
        if (rfb.matches()) {
            String protocol = Integer.parseInt(rfb.group(1)) + "." + Integer.parseInt(rfb.group(2));
            return service("vnc", "VNC", null, "protocol " + protocol, banner, 10, Map.of());
        }
        if (line.startsWith("220")) {
            return greeting220(line, banner, port);
        }
        if (line.startsWith("+OK")) {
            return mail("pop3", line, banner);
        }
        if (line.startsWith("* OK") || line.startsWith("* PREAUTH")) {
            return mail("imap", line, banner);
        }
        if (line.startsWith("-ERR") || line.startsWith("-DENIED") || line.startsWith("-NOAUTH")) {
            return service("redis", "Redis", null, null, banner, 7, Map.of());
        }
        return null;
    }

    private static ServiceInfo parseBinaryGreeting(byte[] data, int length) {
        boolean telnetNegotiation = length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) >= 0xFB;
        if (telnetNegotiation) {
            return service("telnet", null, null, "option negotiation", sanitise(data, length), 8, Map.of());
        }
        boolean mysqlHandshake = length >= 6 && data[3] == 0 && data[4] == 0x0a;
        if (mysqlHandshake) {
            int end = 5;
            while (end < length && data[end] != 0) {
                end++;
            }
            String version = new String(data, 5, end - 5, StandardCharsets.ISO_8859_1);
            if (MYSQL_VERSION.matcher(version).matches()) {
                boolean mariaDb = version.toLowerCase(Locale.ROOT).contains("mariadb");
                return service("mysql", mariaDb ? "MariaDB" : "MySQL", version.replaceFirst("^5\\.5\\.5-", ""),
                        "protocol 10", null, 9, Map.of());
            }
        }
        boolean tlsAlert = length >= 2 && (data[0] & 0xFF) == 0x15 && (data[1] & 0xFF) == 0x03;
        if (tlsAlert) {
            return service(TLS_ALERT, null, null, "answered with a TLS alert", null, 6, Map.of());
        }
        return null;
    }

    private static ServiceInfo ssh(Matcher banner, String sanitised) {
        String protocol = banner.group(1);
        String software = banner.group(2);
        String comment = banner.group(3);
        String product = software;
        String version = null;
        Matcher softwareVersion = SOFTWARE_VERSION.matcher(software);
        if (softwareVersion.matches()) {
            product = softwareVersion.group(1);
            version = softwareVersion.group(2);
        }
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put(SSH_PROTOCOL, protocol);
        attributes.put("ssh.software", software);
        String osHint = sshOsHint(product, (software + " " + (comment == null ? "" : comment)).toLowerCase(Locale.ROOT));
        if (osHint != null) {
            attributes.put(OS_HINT, osHint);
        }
        if (product.equalsIgnoreCase("OpenSSH_for_Windows")) {
            product = "OpenSSH for Windows";
        } else if (product.equalsIgnoreCase("dropbear")) {
            product = "Dropbear";
        }
        String extra = "protocol " + protocol + (comment == null || comment.isBlank() ? "" : "; " + comment.trim());
        return service("ssh", product, version, extra, sanitised, 10, attributes);
    }

    private static String sshOsHint(String product, String softwareAndComment) {
        if (product.equalsIgnoreCase("OpenSSH_for_Windows")) {
            return "Windows";
        }
        if (softwareAndComment.contains("ubuntu")) {
            return "Linux (Ubuntu)";
        }
        if (softwareAndComment.contains("debian")) {
            return "Linux (Debian)";
        }
        if (softwareAndComment.contains("raspbian")) {
            return "Linux (Raspberry Pi OS)";
        }
        if (softwareAndComment.contains("freebsd")) {
            return "FreeBSD";
        }
        if (softwareAndComment.startsWith("dropbear")) {
            return "Linux (embedded)";
        }
        if (softwareAndComment.contains("cisco")) {
            return "Cisco IOS";
        }
        if (softwareAndComment.contains("rosssh")) {
            return "MikroTik RouterOS";
        }
        return null;
    }

    private static ServiceInfo greeting220(String line, String banner, int port) {
        String upper = line.toUpperCase(Locale.ROOT);
        boolean smtp = upper.contains("SMTP") || upper.contains("MAIL");
        boolean ftp = upper.contains("FTP");
        if (!smtp && !ftp) {
            if (port == 25 || port == 587 || port == 465 || port == 2525) {
                return service("smtp", null, null, null, banner, 6, Map.of());
            }
            if (port == 21 || port == 2121) {
                return service("ftp", null, null, null, banner, 6, Map.of());
            }
            return service("unknown", null, null, "220 greeting (ftp or smtp)", banner, 4, Map.of());
        }
        if (smtp) {
            String[] words = line.substring(3).trim().split("\\s+");
            String hostName = words[0].startsWith("-") ? words[0].substring(1) : words[0];
            Map<String, String> attributes = hostName.contains(".") ? Map.of("smtp.hostname", hostName) : Map.of();
            Matcher product = MAIL_PRODUCT.matcher(line);
            return product.find()
                    ? service("smtp", product.group(1), product.group(2), null, banner, 10, attributes)
                    : service("smtp", null, null, null, banner, 9, attributes);
        }
        Matcher product = FTP_PRODUCT.matcher(line);
        return product.find()
                ? service("ftp", product.group(1), product.group(2), null, banner, 10, Map.of())
                : service("ftp", null, null, null, banner, 9, Map.of());
    }

    private static ServiceInfo mail(String name, String line, String banner) {
        Matcher product = MAIL_PRODUCT.matcher(line);
        return product.find()
                ? service(name, product.group(1), product.group(2), null, banner, 10, Map.of())
                : service(name, null, null, null, banner, 9, Map.of());
    }

    private static ServiceInfo service(String name, String product, String version, String extraInfo, String banner,
                                       int confidence, Map<String, String> attributes) {
        return new ServiceInfo(name, product, version, extraInfo, banner, confidence, "banner", null, attributes);
    }

    private static String firstLine(String text) {
        int end = 0;
        while (end < text.length() && text.charAt(end) != '\r' && text.charAt(end) != '\n') {
            end++;
        }
        return text.substring(0, end);
    }

    /** The first line in printable ASCII, truncated: safe to show in a table and to store. */
    public static String sanitise(byte[] data, int length) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < length && text.length() < MAX_BANNER_CHARS; i++) {
            int c = data[i] & 0xFF;
            if (c == '\r' || c == '\n') {
                if (!text.isEmpty()) {
                    break;
                }
                continue;
            }
            text.append(c >= 0x20 && c < 0x7F ? (char) c : '.');
        }
        return text.toString().trim();
    }
}
