package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.ArrayList;
import java.util.List;

/**
 * Flags missing response security headers on HTML pages: Content-Security-Policy, X-Content-Type-
 * Options, X-Frame-Options, Referrer-Policy, Permissions-Policy, and Strict-Transport-Security on
 * https. Reads headers only; sends nothing.
 */
public final class SecurityHeadersRule implements PassiveRule {

    @Override
    public String id() {
        return "security-headers";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        if (exchange.failed() || !isHtml(exchange)) {
            return List.of();
        }
        List<WebFinding> findings = new ArrayList<>();
        if (missing(exchange, "Content-Security-Policy")) {
            findings.add(finding(exchange, Severity.MEDIUM, "missing-csp",
                    "Content-Security-Policy header missing", 693,
                    "The page sends no Content-Security-Policy, so the browser applies no restriction on where "
                            + "scripts, styles and other resources may load from. A policy is a strong defence "
                            + "against cross-site scripting and data injection.",
                    "Add a Content-Security-Policy response header with a restrictive default-src and an explicit "
                            + "allow-list of sources."));
        }
        if (missing(exchange, "X-Content-Type-Options")) {
            findings.add(finding(exchange, Severity.LOW, "missing-x-content-type-options",
                    "X-Content-Type-Options header missing", 693,
                    "Without X-Content-Type-Options: nosniff the browser may guess a response's type and treat it "
                            + "as something it is not.",
                    "Add the response header X-Content-Type-Options: nosniff."));
        }
        if (missing(exchange, "X-Frame-Options") && !hasFrameAncestors(exchange)) {
            findings.add(finding(exchange, Severity.LOW, "missing-x-frame-options",
                    "Clickjacking protection missing", 1021,
                    "Neither X-Frame-Options nor a Content-Security-Policy frame-ancestors directive is present, so "
                            + "the page can be framed by any site, which allows clickjacking.",
                    "Add X-Frame-Options: DENY (or SAMEORIGIN), or a CSP frame-ancestors directive."));
        }
        if (missing(exchange, "Referrer-Policy")) {
            findings.add(finding(exchange, Severity.LOW, "missing-referrer-policy", "Referrer-Policy header missing",
                    693,
                    "No Referrer-Policy is set, so the full URL (which may contain sensitive data) can leak to other "
                            + "sites in the Referer header.",
                    "Add a Referrer-Policy such as strict-origin-when-cross-origin or no-referrer."));
        }
        if (missing(exchange, "Permissions-Policy")) {
            findings.add(finding(exchange, Severity.INFO, "missing-permissions-policy",
                    "Permissions-Policy header missing", 693,
                    "No Permissions-Policy is set, so powerful browser features (camera, microphone, geolocation) "
                            + "are not explicitly restricted.",
                    "Add a Permissions-Policy that disables features the site does not use."));
        }
        if (exchange.https() && missing(exchange, "Strict-Transport-Security")) {
            findings.add(finding(exchange, Severity.MEDIUM, "missing-hsts",
                    "Strict-Transport-Security header missing", 319,
                    "This https page sends no Strict-Transport-Security header, so a browser may still be downgraded "
                            + "to plain http by a network attacker on a later visit.",
                    "Add Strict-Transport-Security: max-age=31536000; includeSubDomains once https is enforced "
                            + "everywhere."));
        }
        return findings;
    }

    private static boolean isHtml(HttpExchange e) {
        String ct = e.contentType().toLowerCase(java.util.Locale.ROOT);
        return ct.contains("text/html") || ct.contains("application/xhtml");
    }

    private static boolean missing(HttpExchange e, String name) {
        return e.responseHeader(name).map(String::isBlank).orElse(true);
    }

    private static boolean hasFrameAncestors(HttpExchange e) {
        return e.responseHeader("Content-Security-Policy")
                .map(v -> v.toLowerCase(java.util.Locale.ROOT).contains("frame-ancestors"))
                .orElse(false);
    }

    static WebFinding finding(HttpExchange e, Severity severity, String code, String name, int cwe,
                              String description, String remediation) {
        return new WebFinding(severity, Confidence.HIGH, code, name, cwe, description, "", e.url(), "",
                remediation, List.of("https://owasp.org/www-project-secure-headers/"));
    }
}
