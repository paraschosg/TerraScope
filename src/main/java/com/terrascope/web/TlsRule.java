package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Flags transport problems seen for the exchange: a page served over plain http, a weak negotiated
 * TLS version, and an expired or self-signed certificate. The certificate is read for inspection
 * only; nothing is sent to verify it.
 */
public final class TlsRule implements PassiveRule {

    @Override
    public String id() {
        return "tls";
    }

    @Override
    public List<WebFinding> check(HttpExchange exchange) {
        if (exchange.failed()) {
            return List.of();
        }
        if (!exchange.https()) {
            return List.of(new WebFinding(Severity.MEDIUM, Confidence.HIGH, "no-tls",
                    "Page served over plain http", 319,
                    "This page is served without TLS, so everything sent and received can be read or altered on the "
                            + "network.",
                    exchange.url(), exchange.url(), "",
                    "Serve the site over https and redirect http to https.",
                    List.of("https://cwe.mitre.org/data/definitions/319.html")));
        }
        var tlsOpt = exchange.tlsDetails();
        if (tlsOpt.isEmpty()) {
            return List.of();
        }
        var tls = tlsOpt.get();
        List<WebFinding> findings = new ArrayList<>();
        String protocol = tls.protocol() == null ? "" : tls.protocol().toUpperCase(Locale.ROOT);
        if (protocol.equals("TLSV1") || protocol.equals("TLSV1.1") || protocol.startsWith("SSL")) {
            findings.add(new WebFinding(Severity.MEDIUM, Confidence.HIGH, "weak-tls-version",
                    "Weak TLS version negotiated", 326,
                    "The connection used " + tls.protocol() + ", a protocol version that is deprecated and has known "
                            + "weaknesses.",
                    tls.protocol() + " / " + tls.cipherSuite(), exchange.url(), "",
                    "Disable TLS 1.0 and 1.1; offer only TLS 1.2 and 1.3.",
                    List.of("https://cwe.mitre.org/data/definitions/326.html")));
        }
        if (tls.expired()) {
            findings.add(new WebFinding(Severity.HIGH, Confidence.HIGH, "cert-expired",
                    "TLS certificate expired", 298,
                    "The server's certificate is outside its validity window (expired "
                            + tls.notAfter() + "). Browsers will warn and the identity is unverifiable.",
                    "notAfter=" + tls.notAfter(), exchange.url(), "",
                    "Renew the certificate and automate renewal.",
                    List.of("https://cwe.mitre.org/data/definitions/298.html")));
        }
        if (tls.selfSigned()) {
            findings.add(new WebFinding(Severity.MEDIUM, Confidence.HIGH, "cert-self-signed",
                    "TLS certificate is self-signed", 295,
                    "The server's certificate is self-signed (subject equals issuer), so clients cannot verify the "
                            + "server's identity through a trusted authority.",
                    "subject=" + tls.subject(), exchange.url(), "",
                    "Use a certificate from a trusted certificate authority.",
                    List.of("https://cwe.mitre.org/data/definitions/295.html")));
        }
        return findings;
    }
}
