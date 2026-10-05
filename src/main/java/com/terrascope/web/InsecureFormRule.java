package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Flags forms that submit over plain http — especially those with a password field — and password
 * fields on a page that allow the browser to store the value (autocomplete not disabled).
 */
public final class InsecureFormRule implements PassiveRule {

    @Override
    public String id() {
        return "insecure-form";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        if (exchange.responseBody().isBlank()) {
            return List.of();
        }
        URI base;
        try {
            base = URI.create(exchange.url());
        } catch (IllegalArgumentException bad) {
            return List.of();
        }
        List<WebFinding> findings = new ArrayList<>();
        for (HtmlScan.RawForm form : new HtmlScan(exchange.responseBody()).forms(base)) {
            boolean actionHttp = form.action().toLowerCase(Locale.ROOT).startsWith("http://");
            if (actionHttp) {
                Severity severity = form.hasPassword() ? Severity.HIGH : Severity.MEDIUM;
                findings.add(new WebFinding(severity, Confidence.HIGH, "form-posts-over-http",
                        form.hasPassword() ? "Login form submits over http" : "Form submits over http", 319,
                        "A form on this page submits to a plain-http URL, so its contents"
                                + (form.hasPassword() ? ", including the password," : "")
                                + " travel unencrypted and can be read on the network.",
                        form.method() + " " + form.action(), exchange.url(), "",
                        "Submit the form to an https URL and serve the page itself over https.",
                        List.of("https://cwe.mitre.org/data/definitions/319.html")));
            }
            if (form.hasPassword() && form.passwordAutocompletes()) {
                findings.add(new WebFinding(Severity.INFO, Confidence.LOW, "password-autocomplete",
                        "Password field allows autocomplete", 522,
                        "A password field does not disable autocomplete, so a shared-computer browser may store the "
                                + "password. This is low risk and often acceptable for personal sites.",
                        form.method() + " " + form.action(), exchange.url(), "",
                        "If the page is used on shared machines, set autocomplete=\"new-password\" (or off) on the "
                                + "password field.",
                        List.of("https://cwe.mitre.org/data/definitions/522.html")));
            }
        }
        return findings;
    }
}
