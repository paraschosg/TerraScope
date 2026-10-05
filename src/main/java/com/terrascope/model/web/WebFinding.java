package com.terrascope.model.web;

import com.terrascope.model.scan.Severity;

import java.util.List;
import java.util.Optional;

/**
 * A passive observation about a web request or response that deserves attention — derived only
 * from what the server sent, never from attacking it.
 *
 * @param severity    how serious it is
 * @param confidence  how sure the check is, given it is passive
 * @param code        stable identifier, e.g. {@code "missing-hsts"}
 * @param name        short title, e.g. "Strict-Transport-Security header missing"
 * @param cweId       CWE identifier, or 0 when none applies
 * @param description what was observed and why it matters
 * @param evidence    a short excerpt of the header, cookie or body that triggered it, redacted
 * @param url         the URL the finding is about
 * @param param       the parameter or field concerned, or empty when it is about the whole response
 * @param remediation what the user can do about it
 * @param references  links or identifiers for further reading
 */
public record WebFinding(
        Severity severity,
        Confidence confidence,
        String code,
        String name,
        int cweId,
        String description,
        String evidence,
        String url,
        String param,
        String remediation,
        List<String> references) {

    public WebFinding {
        references = List.copyOf(references == null ? List.of() : references);
        evidence = evidence == null ? "" : evidence;
        param = param == null ? "" : param;
        description = description == null ? "" : description;
        remediation = remediation == null ? "" : remediation;
    }

    public Optional<String> cwe() {
        return cweId <= 0 ? Optional.empty() : Optional.of("CWE-" + cweId);
    }
}
