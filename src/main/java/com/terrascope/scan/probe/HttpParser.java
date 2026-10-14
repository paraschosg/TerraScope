package com.terrascope.scan.probe;

import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TlsInfo;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Builds the one request service detection sends and reads the start of the answer. Pure functions. */
public final class HttpParser {

    public static final String STATUS = "http.status";
    public static final String SERVER = "http.server";
    public static final String TITLE = "http.title";
    public static final String LOCATION = "http.location";
    /** The {@code WWW-Authenticate} challenge, e.g. "Basic realm=...". */
    public static final String AUTH = "http.auth";

    private static final Pattern STATUS_LINE = Pattern.compile("^HTTP/(\\d(?:\\.\\d)?)\\s+(\\d{3})(?:\\s+(.*))?$");
    private static final Pattern TITLE_ELEMENT =
            Pattern.compile("<title[^>]*>(.*?)</title\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern PRODUCT =
            Pattern.compile("^([^/\\s(]+(?: [^/\\s(]+)*?)(?:/(\\S+))?(?:\\s+\\((.*)\\))?.*$");
    private static final int MAX_TITLE_CHARS = 120;
    private static final int MAX_HEADER_CHARS = 200;

    private HttpParser() {
    }

    /** A plain {@code GET /}. It carries no credentials, no cookies and no body. */
    public static byte[] request(String hostHeader) {
        String request = "GET / HTTP/1.1\r\n"
                + "Host: " + hostHeader + "\r\n"
                + "User-Agent: TerraScope (service detection)\r\n"
                + "Accept: */*\r\n"
                + "Connection: close\r\n\r\n";
        return request.getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * @param tls details of the TLS session the answer came through, or null for plain HTTP
     * @return the service, or null when the bytes are not an HTTP response
     */
    public static ServiceInfo parse(byte[] data, int length, TlsInfo tls) {
        if (length < 12) {
            return null;
        }
        String text = new String(data, 0, length, StandardCharsets.ISO_8859_1);
        int headEnd = text.indexOf("\r\n\r\n");
        int bodyStart = headEnd < 0 ? -1 : headEnd + 4;
        if (headEnd < 0) {
            headEnd = text.indexOf("\n\n");
            bodyStart = headEnd < 0 ? -1 : headEnd + 2;
        }
        String[] lines = (headEnd < 0 ? text : text.substring(0, headEnd)).split("\\r?\\n");
        Matcher status = STATUS_LINE.matcher(lines[0].trim());
        if (!status.matches()) {
            return null;
        }
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("http.version", status.group(1));
        attributes.put(STATUS, status.group(2));
        readHeaders(lines, attributes);
        if (bodyStart > 0 && bodyStart < text.length()) {
            readTitle(text.substring(bodyStart), attributes);
        }
        String server = attributes.get(SERVER);
        String product = null;
        String version = null;
        String extraInfo = null;
        if (server != null && !server.isBlank()) {
            Matcher parts = PRODUCT.matcher(server);
            product = parts.matches() ? parts.group(1) : server;
            version = parts.matches() ? parts.group(2) : null;
            extraInfo = parts.matches() ? parts.group(3) : null;
            String osHint = osHint(server.toLowerCase(Locale.ROOT));
            if (osHint != null) {
                attributes.put(BannerParser.OS_HINT, osHint);
            }
        }
        String banner = clean(lines[0].trim(), BannerParser.MAX_BANNER_CHARS);
        return new ServiceInfo(tls != null ? "https" : "http", product, version, extraInfo, banner, 10,
                tls != null ? "tls+http" : "http", tls, attributes);
    }

    private static void readHeaders(String[] lines, Map<String, String> attributes) {
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String value = clean(lines[i].substring(colon + 1).trim(), MAX_HEADER_CHARS);
            switch (lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT)) {
                case "server" -> attributes.put(SERVER, value);
                case "x-powered-by" -> attributes.put("http.powered-by", value);
                case "www-authenticate" -> attributes.put(AUTH, value);
                case "location" -> attributes.put(LOCATION, value);
                case "content-type" -> attributes.put("http.content-type", value);
                default -> {
                }
            }
        }
    }

    /** The body was decoded byte for byte to keep offsets exact; titles are usually UTF-8. */
    private static void readTitle(String body, Map<String, String> attributes) {
        Matcher title = TITLE_ELEMENT.matcher(body);
        if (title.find()) {
            String decoded = new String(title.group(1).getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
            attributes.put(TITLE, clean(decoded.replaceAll("\\s+", " ").trim(), MAX_TITLE_CHARS));
        }
    }

    private static String osHint(String server) {
        if (server.contains("microsoft-iis") || server.contains("microsoft-httpapi")) {
            return "Windows";
        }
        if (server.contains("ubuntu")) {
            return "Linux (Ubuntu)";
        }
        if (server.contains("debian")) {
            return "Linux (Debian)";
        }
        if (server.contains("centos") || server.contains("red hat") || server.contains("rhel")) {
            return "Linux (RHEL family)";
        }
        if (server.contains("(unix)")) {
            return "Unix-like";
        }
        if (server.contains("(win32)") || server.contains("(win64)")) {
            return "Windows";
        }
        return null;
    }

    /** Without control characters and truncated: the text ends up in tables and in the history. */
    static String clean(String text, int maxChars) {
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < text.length() && cleaned.length() < maxChars; i++) {
            char c = text.charAt(i);
            cleaned.append(Character.isISOControl(c) ? ' ' : c);
        }
        return cleaned.toString().trim();
    }
}
