package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.List;
import java.util.Locale;

/**
 * Flags a response that carries session state (it sets a cookie, or the request was authenticated)
 * yet does not forbid caching. A shared or browser cache could then keep sensitive content.
 */
public final class CacheControlRule implements PassiveRule {

    @Override
    public String id() {
        return "cacheable-sensitive";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        if (exchange.failed()) {
            return List.of();
        }
        boolean sensitive = !exchange.responseHeaders("Set-Cookie").isEmpty()
                || exchange.requestHeader("Authorization").isPresent()
                || exchange.requestHeader("Cookie").isPresent();
        if (!sensitive) {
            return List.of();
        }
        String cacheControl = exchange.responseHeader("Cache-Control").orElse("").toLowerCase(Locale.ROOT);
        boolean forbidden = cacheControl.contains("no-store")
                || (cacheControl.contains("private") && cacheControl.contains("no-cache"));
        if (forbidden) {
            return List.of();
        }
        return List.of(new WebFinding(Severity.LOW, Confidence.MEDIUM, "cacheable-sensitive",
                "Sensitive response may be cacheable", 525,
                "This response is tied to a session (it sets or uses a cookie) but does not set Cache-Control: "
                        + "no-store, so a browser or shared proxy cache could retain private content.",
                "Cache-Control: " + (cacheControl.isBlank() ? "<not set>" : cacheControl),
                exchange.url(), "",
                "Send Cache-Control: no-store (or private, no-cache) on responses that depend on the session.",
                List.of("https://cwe.mitre.org/data/definitions/525.html")));
    }
}
