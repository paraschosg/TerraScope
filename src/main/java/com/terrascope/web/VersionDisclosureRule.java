package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Flags server and framework version numbers disclosed in response headers (Server, X-Powered-By,
 * X-AspNet-Version, X-AspNetMvc-Version, X-Generator). A bare product name without a version is not
 * flagged.
 */
public final class VersionDisclosureRule implements PassiveRule {

    private static final List<String> HEADERS =
            List.of("Server", "X-Powered-By", "X-AspNet-Version", "X-AspNetMvc-Version", "X-Generator");
    private static final Pattern VERSION = Pattern.compile("\\d+\\.\\d+");

    @Override
    public String id() {
        return "version-disclosure";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        List<WebFinding> findings = new ArrayList<>();
        for (String name : HEADERS) {
            String value = exchange.responseHeader(name).orElse("");
            if (value.isBlank() || !VERSION.matcher(value).find()) {
                continue;
            }
            findings.add(new WebFinding(Severity.LOW, Confidence.HIGH, "version-disclosure",
                    "Software version disclosed in " + name, 200,
                    "The " + name + " header reveals a software version (\"" + value + "\"). Exact versions help an "
                            + "attacker look up known vulnerabilities for that release.",
                    name + ": " + value, exchange.url(), name,
                    "Remove or shorten the " + name + " header so it does not reveal the exact version.",
                    List.of("https://owasp.org/www-project-web-security-testing-guide/")));
        }
        return findings;
    }
}
