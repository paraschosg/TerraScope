package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Flags Set-Cookie headers that omit Secure, HttpOnly or SameSite. The cookie name is kept for the
 * evidence; its value is never stored (the exchange's headers are already redacted).
 */
public final class CookieSecurityRule implements PassiveRule {

    @Override
    public String id() {
        return "cookie-security";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        List<WebFinding> findings = new ArrayList<>();
        for (String raw : exchange.responseHeaders("Set-Cookie")) {
            String cookieName = cookieName(raw);
            String flags = raw.toLowerCase(Locale.ROOT);
            List<String> missing = new ArrayList<>();
            if (exchange.https() && !flags.contains("secure")) {
                missing.add("Secure");
            }
            if (!flags.contains("httponly")) {
                missing.add("HttpOnly");
            }
            if (!flags.contains("samesite")) {
                missing.add("SameSite");
            }
            if (missing.isEmpty()) {
                continue;
            }
            Severity severity = missing.contains("Secure") || missing.contains("HttpOnly")
                    ? Severity.MEDIUM : Severity.LOW;
            findings.add(new WebFinding(severity, Confidence.HIGH, "cookie-missing-flags",
                    "Cookie without " + String.join(", ", missing), 1004,
                    "The cookie \"" + cookieName + "\" is set without " + String.join(", ", missing)
                            + ". HttpOnly keeps it from scripts, Secure keeps it off plain http, and SameSite limits "
                            + "its use in cross-site requests.",
                    cookieName + "=<redacted>; " + String.join("; ", missing) + " not set",
                    exchange.url(), cookieName,
                    "Set the cookie with the HttpOnly, Secure and SameSite attributes.",
                    List.of("https://owasp.org/www-community/controls/SecureCookieAttribute")));
        }
        return findings;
    }

    private static String cookieName(String setCookie) {
        int eq = setCookie.indexOf('=');
        if (eq <= 0) {
            return setCookie.split(";", 2)[0].trim();
        }
        return setCookie.substring(0, eq).trim();
    }
}
