package com.terrascope.model.web;

import java.util.Objects;

/**
 * One HTTP header line. The value is already redacted when the header is one TerraScope treats as
 * a secret (see {@link #redacted()}); stored and reported values never contain credentials.
 *
 * @param name  header name as sent, e.g. {@code Content-Type}
 * @param value header value, possibly redacted
 */
public record WebHeader(String name, String value) {

    public WebHeader {
        Objects.requireNonNull(name, "name");
        value = value == null ? "" : value;
    }

    /** True when this header carries a credential that TerraScope redacts by default. */
    public boolean secret() {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.equals("authorization")
                || lower.equals("proxy-authorization")
                || lower.equals("cookie")
                || lower.equals("set-cookie");
    }

    /** This header with its value replaced by a redaction marker when it is a secret. */
    public WebHeader redacted() {
        return secret() ? new WebHeader(name, "<redacted>") : this;
    }
}
