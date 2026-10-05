package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.List;
import java.util.Locale;

/**
 * Flags a permissive CORS policy: Access-Control-Allow-Origin of {@code *}, or an origin reflected
 * from the request together with Access-Control-Allow-Credentials: true (which exposes authenticated
 * responses to any site).
 */
public final class CorsRule implements PassiveRule {

    @Override
    public String id() {
        return "cors";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        String allowOrigin = exchange.responseHeader("Access-Control-Allow-Origin").orElse("");
        if (allowOrigin.isBlank()) {
            return List.of();
        }
        boolean credentials = exchange.responseHeader("Access-Control-Allow-Credentials")
                .map(v -> v.equalsIgnoreCase("true")).orElse(false);
        String requestOrigin = exchange.requestHeader("Origin").orElse("");

        if (allowOrigin.equals("*")) {
            Severity severity = credentials ? Severity.HIGH : Severity.LOW;
            return List.of(new WebFinding(severity, Confidence.HIGH, "cors-wildcard",
                    "CORS allows any origin", 942,
                    "Access-Control-Allow-Origin is \"*\"" + (credentials
                            ? " together with Allow-Credentials: true, which browsers reject but signals an unsafe "
                            + "intent and may expose data to any site." : ", so any website may read this response."),
                    "Access-Control-Allow-Origin: *" + (credentials ? "; Allow-Credentials: true" : ""),
                    exchange.url(), "",
                    "Return a specific allowed origin, or none; never combine a wildcard with credentials.",
                    List.of("https://cwe.mitre.org/data/definitions/942.html")));
        }
        if (credentials && !requestOrigin.isBlank()
                && allowOrigin.equalsIgnoreCase(requestOrigin)) {
            return List.of(new WebFinding(Severity.HIGH, Confidence.MEDIUM, "cors-reflected-origin",
                    "CORS reflects the request origin with credentials", 942,
                    "The server echoes the request's Origin into Access-Control-Allow-Origin and allows credentials. "
                            + "That lets any site read authenticated responses on behalf of a logged-in user.",
                    "Access-Control-Allow-Origin: " + allowOrigin + "; Allow-Credentials: true",
                    exchange.url(), "",
                    "Allow only an explicit list of trusted origins when credentials are permitted.",
                    List.of("https://cwe.mitre.org/data/definitions/942.html")));
        }
        return List.of();
    }
}
