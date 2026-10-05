package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.WebFinding;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Renders a web review to an HTML or JSON report. The inputs are the already-redacted session data,
 * so the report carries no credentials. Nothing here touches the network or the file system; the
 * caller writes the returned text where the user chose.
 */
public final class WebReviewReport {

    /** What a report covers. */
    public record Data(List<String> origins, Instant generatedAt, boolean spider,
                       List<WebFinding> findings, List<HttpExchange> exchanges, SiteNode siteTree) {
        public Data {
            origins = List.copyOf(origins);
            findings = List.copyOf(findings);
            exchanges = List.copyOf(exchanges);
        }
    }

    private WebReviewReport() {
    }

    // --- JSON ----------------------------------------------------------------------------------

    public static String json(Data data) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"tool\": \"TerraScope web review (passive)\",\n");
        sb.append("  \"generatedAt\": ").append(q(data.generatedAt().toString())).append(",\n");
        sb.append("  \"mode\": ").append(q(data.spider() ? "spider" : "proxy")).append(",\n");
        sb.append("  \"origins\": ").append(stringArray(data.origins())).append(",\n");
        sb.append("  \"counts\": {");
        Map<Severity, Integer> bySeverity = countBySeverity(data.findings());
        List<String> counts = new ArrayList<>();
        counts.add("\"exchanges\": " + data.exchanges().size());
        counts.add("\"findings\": " + data.findings().size());
        for (Severity s : Severity.values()) {
            counts.add(q(s.name().toLowerCase(Locale.ROOT)) + ": " + bySeverity.getOrDefault(s, 0));
        }
        sb.append(String.join(", ", counts)).append("},\n");
        sb.append("  \"findings\": [\n");
        for (int i = 0; i < data.findings().size(); i++) {
            WebFinding f = data.findings().get(i);
            sb.append("    {");
            sb.append("\"severity\": ").append(q(f.severity().name())).append(", ");
            sb.append("\"confidence\": ").append(q(f.confidence().name())).append(", ");
            sb.append("\"code\": ").append(q(f.code())).append(", ");
            sb.append("\"name\": ").append(q(f.name())).append(", ");
            sb.append("\"cwe\": ").append(f.cweId()).append(", ");
            sb.append("\"url\": ").append(q(f.url())).append(", ");
            sb.append("\"param\": ").append(q(f.param())).append(", ");
            sb.append("\"description\": ").append(q(f.description())).append(", ");
            sb.append("\"evidence\": ").append(q(f.evidence())).append(", ");
            sb.append("\"remediation\": ").append(q(f.remediation())).append(", ");
            sb.append("\"references\": ").append(stringArray(f.references()));
            sb.append("}").append(i == data.findings().size() - 1 ? "\n" : ",\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    // --- HTML ----------------------------------------------------------------------------------

    public static String html(Data data) {
        Map<Severity, Integer> bySeverity = countBySeverity(data.findings());
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">");
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">");
        sb.append("<title>TerraScope web review</title><style>");
        sb.append("body{font-family:Segoe UI,Arial,sans-serif;margin:0;background:#faf9f7;color:#2b2a27;}");
        sb.append("header{background:#f2efe9;padding:24px 32px;border-bottom:1px solid #e0dcd3;}");
        sb.append("h1{margin:0 0 4px;font-size:20px;} .sub{color:#6b665c;font-size:13px;}");
        sb.append("main{padding:24px 32px;max-width:960px;} .pill{display:inline-block;padding:2px 8px;");
        sb.append("border-radius:10px;font-size:12px;margin-right:6px;border:1px solid #d9d4c9;}");
        sb.append(".HIGH{background:#f6dede;border-color:#e0a3a3;} .MEDIUM{background:#f8ecd6;border-color:#e0c488;}");
        sb.append(".LOW{background:#eef1e3;border-color:#c3cda0;} .INFO{background:#e7eef3;border-color:#a9c3d4;}");
        sb.append(".finding{border:1px solid #e0dcd3;border-radius:8px;padding:14px 16px;margin:12px 0;");
        sb.append("background:#fff;} .finding h3{margin:0 0 6px;font-size:15px;} .meta{color:#6b665c;");
        sb.append("font-size:12px;margin-bottom:8px;word-break:break-all;} pre{background:#f4f2ee;padding:8px;");
        sb.append("border-radius:6px;overflow:auto;font-size:12px;white-space:pre-wrap;word-break:break-all;}");
        sb.append(".rem{margin-top:8px;} .notice{background:#eef1e3;border:1px solid #c3cda0;border-radius:8px;");
        sb.append("padding:10px 14px;font-size:13px;margin:16px 0;}</style></head><body>");
        sb.append("<header><h1>TerraScope web review</h1>");
        sb.append("<div class=\"sub\">Passive review (no attack payloads) of ")
                .append(esc(String.join(", ", data.origins())))
                .append(" &middot; ").append(esc(data.generatedAt().toString()))
                .append(" &middot; ").append(data.spider() ? "Spider" : "Proxy").append("</div></header><main>");
        sb.append("<div class=\"notice\">Only review sites you own or are explicitly authorised to test. ");
        sb.append("Credentials in requests and responses are redacted in this report.</div>");
        sb.append("<p>");
        for (Severity s : new Severity[]{Severity.HIGH, Severity.MEDIUM, Severity.LOW, Severity.INFO}) {
            sb.append("<span class=\"pill ").append(s.name()).append("\">").append(s.label()).append(": ")
                    .append(bySeverity.getOrDefault(s, 0)).append("</span>");
        }
        sb.append("<span class=\"pill\">Exchanges: ").append(data.exchanges().size()).append("</span></p>");

        List<WebFinding> sorted = new ArrayList<>(data.findings());
        sorted.sort((a, b) -> Integer.compare(b.severity().ordinal(), a.severity().ordinal()));
        if (sorted.isEmpty()) {
            sb.append("<p>No findings were reported.</p>");
        }
        for (WebFinding f : sorted) {
            sb.append("<div class=\"finding\"><h3><span class=\"pill ").append(f.severity().name()).append("\">")
                    .append(f.severity().label()).append("</span> ").append(esc(f.name())).append("</h3>");
            sb.append("<div class=\"meta\">").append(esc(f.url()));
            if (!f.param().isEmpty()) {
                sb.append(" &middot; ").append(esc(f.param()));
            }
            sb.append(" &middot; confidence ").append(f.confidence().label());
            f.cwe().ifPresent(c -> sb.append(" &middot; ").append(c));
            sb.append("</div>");
            sb.append("<div>").append(esc(f.description())).append("</div>");
            if (!f.evidence().isEmpty()) {
                sb.append("<pre>").append(esc(f.evidence())).append("</pre>");
            }
            sb.append("<div class=\"rem\"><strong>Remediation.</strong> ").append(esc(f.remediation()))
                    .append("</div>");
            sb.append("</div>");
        }
        sb.append("</main></body></html>");
        return sb.toString();
    }

    private static Map<Severity, Integer> countBySeverity(List<WebFinding> findings) {
        Map<Severity, Integer> counts = new TreeMap<>();
        for (WebFinding f : findings) {
            counts.merge(f.severity(), 1, Integer::sum);
        }
        return counts;
    }

    private static String stringArray(List<String> values) {
        List<String> quoted = new ArrayList<>();
        for (String v : values) {
            quoted.add(q(v));
        }
        return "[" + String.join(", ", quoted) + "]";
    }

    private static String q(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append("\"").toString();
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
