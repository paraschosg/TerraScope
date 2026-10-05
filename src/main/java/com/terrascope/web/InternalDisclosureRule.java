package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Flags private IP addresses and internal file-system paths leaked in a response body — things like
 * {@code 10.0.0.5}, {@code C:\\inetpub\\...} or {@code /var/www/...} that disclose internal layout.
 */
public final class InternalDisclosureRule implements PassiveRule {

    private static final Pattern PRIVATE_IP = Pattern.compile(
            "\\b(10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}"
                    + "|192\\.168\\.\\d{1,3}\\.\\d{1,3}"
                    + "|172\\.(1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3})\\b");
    private static final Pattern WINDOWS_PATH = Pattern.compile("[A-Za-z]:\\\\(?:[^\\s\"'<>|]+\\\\)+[^\\s\"'<>|]+");
    private static final Pattern UNIX_PATH = Pattern.compile("(?:/(?:var|etc|home|usr|opt|root)/)[^\\s\"'<>]+");

    @Override
    public String id() {
        return "internal-disclosure";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        String body = exchange.responseBody();
        if (body.isBlank()) {
            return List.of();
        }
        Matcher ip = PRIVATE_IP.matcher(body);
        if (ip.find()) {
            return List.of(find(exchange, "Private IP address disclosed", 200,
                    "The response body contains a private network address (\"" + ip.group()
                            + "\"), which reveals internal network layout.",
                    ip.group(), "Remove internal addresses from responses sent to users."));
        }
        Matcher win = WINDOWS_PATH.matcher(body);
        if (win.find()) {
            return List.of(find(exchange, "Internal file path disclosed", 200,
                    "The response body contains an absolute file-system path (\"" + win.group()
                            + "\"), which reveals internal server layout.",
                    win.group(), "Return generic messages and keep absolute paths out of responses."));
        }
        Matcher unix = UNIX_PATH.matcher(body);
        if (unix.find()) {
            return List.of(find(exchange, "Internal file path disclosed", 200,
                    "The response body contains an absolute file-system path (\"" + unix.group()
                            + "\"), which reveals internal server layout.",
                    unix.group(), "Return generic messages and keep absolute paths out of responses."));
        }
        return List.of();
    }

    private static WebFinding find(HttpExchange e, String name, int cwe, String description, String evidence,
                                   String remediation) {
        return new WebFinding(Severity.LOW, Confidence.MEDIUM, "internal-disclosure", name, cwe, description,
                evidence, e.url(), "", remediation, List.of("https://cwe.mitre.org/data/definitions/200.html"));
    }
}
