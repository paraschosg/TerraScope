package com.terrascope.ui.scan;

import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TlsInfo;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Writes a scan result as JSON (everything) or CSV (one row per device and listed port). Pure
 * functions, thread-safe; the screen writes the text to the file the user chose, off the JavaFX
 * thread.
 */
final class ScanExport {

    enum Format {
        JSON("json"), CSV("csv");

        private final String extension;

        Format(String extension) {
            this.extension = extension;
        }

        String extension() {
            return extension;
        }

        /** By file name; JSON unless the name ends in .csv. */
        static Format of(String fileName) {
            return fileName.toLowerCase(Locale.ROOT).endsWith(".csv") ? CSV : JSON;
        }
    }

    static final List<String> CSV_HEADER = List.of("address", "hostname", "mac", "vendor", "status", "port", "protocol",
            "state", "reason", "service", "product", "version");

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT);

    private ScanExport() {
    }

    static String write(ScanResult result, Format format) {
        return format == Format.CSV ? csv(result) : json(result);
    }

    /** "scan-192.168.1.0-24-2026-09-30-0841.json" */
    static String suggestedName(ScanResult result, Format format, java.time.ZoneId zone) {
        String target = result.request().targets().replaceAll("[^0-9A-Za-z.\\-]+", "-").replaceAll("-+", "-");
        if (target.length() > 40) {
            target = target.substring(0, 40);
        }
        target = target.replaceAll("^-|-$", "");
        String when = FILE_TIME.format(result.startedAt().atZone(zone));
        return "scan-" + (target.isEmpty() ? "" : target + "-") + when + "." + format.extension();
    }

    // CSV ------------------------------------------------------------------------------------------

    static String csv(ScanResult result) {
        StringBuilder out = new StringBuilder();
        row(out, CSV_HEADER);
        for (Host host : result.hosts()) {
            String name = host.hostnames().isEmpty() ? "" : host.hostnames().getFirst();
            List<String> base = List.of(host.address(), name, nz(host.mac()), nz(host.vendor()),
                    host.status().name().toLowerCase(Locale.ROOT));
            if (host.ports().isEmpty()) {
                List<String> cells = new ArrayList<>(base);
                cells.addAll(List.of("", "", "", "", "", "", ""));
                row(out, cells);
                continue;
            }
            for (PortResult port : host.ports()) {
                ServiceInfo service = port.service();
                List<String> cells = new ArrayList<>(base);
                cells.addAll(List.of(Integer.toString(port.port()), port.protocol().label(), port.state().label(),
                        nz(port.reason()), service == null ? "" : nz(service.name()),
                        service == null ? "" : nz(service.product()), service == null ? "" : nz(service.version())));
                row(out, cells);
            }
        }
        return out.toString();
    }

    private static void row(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(csvCell(cells.get(i)));
        }
        out.append("\r\n");
    }

    /** Quotes cells with commas, quotes or line breaks; neutralises leading formula characters. */
    static String csvCell(String value) {
        String text = value == null ? "" : value;
        if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0 && !text.matches("-?\\d+(\\.\\d+)?")) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    // JSON -----------------------------------------------------------------------------------------

    static String json(ScanResult result) {
        Map<String, Object> root = new java.util.LinkedHashMap<>();
        root.put("format", "terrascope-scan-1");
        root.put("jobId", result.jobId());
        root.put("state", result.state().name().toLowerCase(Locale.ROOT));
        root.put("startedAt", result.startedAt());
        root.put("finishedAt", result.finishedAt());
        root.put("engineVersion", result.engineVersion());
        root.put("error", result.error());
        root.put("hostsScanned", result.hostsScanned());
        root.put("request", request(result.request()));
        root.put("hosts", result.hosts().stream().map(ScanExport::host).toList());
        root.put("findings", result.findings().stream().map(ScanExport::finding).toList());
        StringBuilder out = new StringBuilder();
        value(out, root, 0);
        out.append('\n');
        return out.toString();
    }

    private static Map<String, Object> request(ScanRequest request) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("targets", request.targets());
        map.put("ports", request.ports());
        map.put("profile", request.profileId());
        map.put("engine", request.engine().name().toLowerCase(Locale.ROOT));
        map.put("discoverHosts", request.discoverHosts());
        map.put("scanPorts", request.scanPorts());
        map.put("detectServices", request.detectServices());
        map.put("detectOs", request.detectOs());
        map.put("timing", request.timing() == null ? null : request.timing().name().toLowerCase(Locale.ROOT));
        map.put("extraNmapArguments", request.extraNmapArguments());
        return map;
    }

    private static Map<String, Object> host(Host host) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("address", host.address());
        map.put("addressType", host.addressType());
        map.put("mac", host.mac());
        map.put("vendor", host.vendor());
        map.put("hostnames", host.hostnames());
        map.put("status", host.status().name().toLowerCase(Locale.ROOT));
        map.put("statusReason", host.statusReason());
        map.put("rttMicros", host.rttMicros());
        map.put("gateway", host.gateway());
        map.put("engine", host.engine());
        map.put("seenAt", host.seenAt());
        map.put("ports", host.ports().stream().map(ScanExport::port).toList());
        map.put("otherPorts", host.otherPorts().stream().map(ScanExport::group).toList());
        map.put("osGuesses", host.osGuesses().stream().map(ScanExport::os).toList());
        return map;
    }

    private static Map<String, Object> port(PortResult port) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("port", port.port());
        map.put("protocol", port.protocol().label());
        map.put("state", port.state().label());
        map.put("reason", port.reason());
        map.put("latencyMicros", port.latencyMicros());
        map.put("service", port.service() == null ? null : service(port.service()));
        return map;
    }

    private static Map<String, Object> service(ServiceInfo service) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("name", service.name());
        map.put("product", service.product());
        map.put("version", service.version());
        map.put("extraInfo", service.extraInfo());
        map.put("banner", service.banner());
        map.put("confidence", service.confidence());
        map.put("method", service.method());
        map.put("tls", service.tls() == null ? null : tls(service.tls()));
        map.put("attributes", new TreeMap<>(service.attributes()));
        return map;
    }

    private static Map<String, Object> tls(TlsInfo tls) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("protocol", tls.protocol());
        map.put("cipherSuite", tls.cipherSuite());
        map.put("subject", tls.subject());
        map.put("issuer", tls.issuer());
        map.put("subjectAltNames", tls.subjectAltNames());
        map.put("notBefore", tls.notBefore());
        map.put("notAfter", tls.notAfter());
        map.put("selfSigned", tls.selfSigned());
        map.put("expired", tls.expired());
        map.put("publicKey", tls.publicKey());
        map.put("signatureAlgorithm", tls.signatureAlgorithm());
        map.put("sha256Fingerprint", tls.sha256Fingerprint());
        map.put("chainLength", tls.chainLength());
        return map;
    }

    private static Map<String, Object> group(PortGroup group) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("protocol", group.protocol().label());
        map.put("state", group.state().label());
        map.put("count", group.count());
        map.put("reason", group.reason());
        return map;
    }

    private static Map<String, Object> os(OsGuess guess) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("family", guess.family());
        map.put("detail", guess.detail());
        map.put("confidence", guess.confidence());
        map.put("source", guess.source());
        map.put("evidence", guess.evidence());
        return map;
    }

    private static Map<String, Object> finding(Finding finding) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("severity", finding.severity().name().toLowerCase(Locale.ROOT));
        map.put("code", finding.code());
        map.put("title", finding.title());
        map.put("detail", finding.detail());
        map.put("hostAddress", finding.hostAddress());
        map.put("port", finding.port());
        map.put("advice", finding.advice());
        return map;
    }

    private static void value(StringBuilder out, Object value, int depth) {
        switch (value) {
            case null -> out.append("null");
            case String text -> string(out, text);
            case Boolean bool -> out.append(bool);
            case Number number -> out.append(number);
            case Instant instant -> string(out, DateTimeFormatter.ISO_INSTANT.format(instant.atOffset(ZoneOffset.UTC)));
            case Map<?, ?> map -> {
                if (map.isEmpty()) {
                    out.append("{}");
                    return;
                }
                out.append("{\n");
                int i = 0;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    indent(out, depth + 1);
                    string(out, String.valueOf(entry.getKey()));
                    out.append(": ");
                    value(out, entry.getValue(), depth + 1);
                    out.append(++i < map.size() ? ",\n" : "\n");
                }
                indent(out, depth);
                out.append('}');
            }
            case List<?> list -> {
                if (list.isEmpty()) {
                    out.append("[]");
                    return;
                }
                out.append("[\n");
                for (int i = 0; i < list.size(); i++) {
                    indent(out, depth + 1);
                    value(out, list.get(i), depth + 1);
                    out.append(i + 1 < list.size() ? ",\n" : "\n");
                }
                indent(out, depth);
                out.append(']');
            }
            default -> string(out, value.toString());
        }
    }

    private static void indent(StringBuilder out, int depth) {
        out.append("  ".repeat(depth));
    }

    static void string(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
