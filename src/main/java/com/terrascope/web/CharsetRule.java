package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.List;
import java.util.Locale;

/**
 * Flags a text/html response whose Content-Type does not declare a charset. A browser then guesses
 * the encoding, which has in the past enabled encoding-based cross-site scripting.
 */
public final class CharsetRule implements PassiveRule {

    @Override
    public String id() {
        return "charset";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        if (exchange.failed()) {
            return List.of();
        }
        String ct = exchange.contentType().toLowerCase(Locale.ROOT);
        if (!ct.contains("text/html")) {
            return List.of();
        }
        if (ct.contains("charset=")) {
            return List.of();
        }
        return List.of(new WebFinding(Severity.INFO, Confidence.MEDIUM, "charset-not-set",
                "Character set not declared", 173,
                "The HTML response does not declare a character set in its Content-Type, so the browser must guess "
                        + "the encoding.",
                "Content-Type: " + (exchange.contentType().isBlank() ? "<not set>" : exchange.contentType()),
                exchange.url(), "",
                "Declare the charset, e.g. Content-Type: text/html; charset=utf-8.",
                List.of("https://cwe.mitre.org/data/definitions/173.html")));
    }
}
