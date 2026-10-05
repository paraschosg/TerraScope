package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Flags verbose error output and stack traces leaked in a response body — Java, PHP, .NET, Python,
 * Node and SQL error signatures. These reveal internal paths, class names and query structure. The
 * rule reads the body excerpt the engine already captured; it never provokes an error.
 */
public final class StackTraceRule implements PassiveRule {

    private static final Pattern[] SIGNATURES = {
            Pattern.compile("\\b([a-z0-9_.]+\\.)+[A-Z][A-Za-z0-9_]*(Exception|Error)\\b"),
            Pattern.compile("(?m)^\\s+at [a-zA-Z0-9_.$]+\\([A-Za-z0-9_]+\\.java:\\d+\\)"),
            Pattern.compile("Traceback \\(most recent call last\\)"),
            Pattern.compile("(?i)<b>(Warning|Fatal error|Notice)</b>:.*on line"),
            Pattern.compile("(?i)Stack Trace:\\s"),
            Pattern.compile("(?i)System\\.[A-Za-z.]+Exception"),
            Pattern.compile("(?i)(SQLSTATE|ORA-\\d{5}|SQL syntax.*MySQL|PostgreSQL.*ERROR)"),
    };

    @Override
    public String id() {
        return "stack-trace";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        String body = exchange.responseBody();
        if (body.isBlank()) {
            return List.of();
        }
        for (Pattern pattern : SIGNATURES) {
            Matcher m = pattern.matcher(body);
            if (m.find()) {
                String evidence = body.substring(m.start(), Math.min(body.length(), m.start() + 160)).strip();
                Severity severity = exchange.status() >= 500 ? Severity.MEDIUM : Severity.LOW;
                return List.of(new WebFinding(severity, Confidence.MEDIUM, "stack-trace-leak",
                        "Server error detail leaked in response", 209,
                        "The response body contains an error message or stack trace. These reveal internal file "
                                + "paths, class or table names and framework versions that help an attacker.",
                        evidence, exchange.url(), "",
                        "Return a generic error page to users and log the detail server-side only; disable debug "
                                + "mode in production.",
                        List.of("https://cwe.mitre.org/data/definitions/209.html")));
            }
        }
        return List.of();
    }
}
