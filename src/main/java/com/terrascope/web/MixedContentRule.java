package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.net.URI;
import java.util.List;

/**
 * Flags an https page that references sub-resources over plain http (mixed content). Such resources
 * can be tampered with on the network even though the page itself is encrypted.
 */
public final class MixedContentRule implements PassiveRule {

    @Override
    public String id() {
        return "mixed-content";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        if (!exchange.https() || exchange.responseBody().isBlank()) {
            return List.of();
        }
        URI base;
        try {
            base = URI.create(exchange.url());
        } catch (IllegalArgumentException bad) {
            return List.of();
        }
        for (HtmlScan.Resource resource : new HtmlScan(exchange.responseBody()).resources(base)) {
            if (resource.url().toLowerCase(java.util.Locale.ROOT).startsWith("http://")) {
                boolean active = resource.kind().equals("script") || resource.kind().equals("iframe")
                        || resource.kind().equals("object");
                return List.of(new WebFinding(active ? Severity.MEDIUM : Severity.LOW, Confidence.HIGH,
                        "mixed-content", "Mixed content on an https page", 319,
                        "This secure page loads a resource over plain http (" + resource.kind() + "). A network "
                                + "attacker can read or alter that resource, undermining the page's encryption.",
                        resource.url(), exchange.url(), "",
                        "Serve every sub-resource over https, or use protocol-relative or https URLs.",
                        List.of("https://developer.mozilla.org/docs/Web/Security/Mixed_content")));
            }
        }
        return List.of();
    }
}
