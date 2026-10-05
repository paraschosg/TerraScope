package com.terrascope.web;

import com.terrascope.model.web.WebHeader;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedactionTest {

    @Test
    void redactsCredentialHeaders() {
        List<WebHeader> redacted = Redaction.headers(List.of(
                new WebHeader("Authorization", "Bearer secret-token-value"),
                new WebHeader("Cookie", "sid=abcdef"),
                new WebHeader("Set-Cookie", "sid=abcdef; Path=/"),
                new WebHeader("Accept", "text/html")));
        assertEquals("<redacted>", redacted.get(0).value());
        assertEquals("<redacted>", redacted.get(1).value());
        assertEquals("<redacted>", redacted.get(2).value());
        assertEquals("text/html", redacted.get(3).value());
    }

    @Test
    void masksPasswordLikeFieldsInFormBody() {
        String body = "user=alex&password=hunter2&token=xyz&keep=visible";
        String out = Redaction.body(body, "application/x-www-form-urlencoded", 1000);
        assertFalse(out.contains("hunter2"), "password value must be gone");
        assertFalse(out.contains("xyz"), "token value must be gone");
        assertTrue(out.contains("keep=visible"), "ordinary fields stay");
        assertTrue(out.contains("user=alex"));
    }

    @Test
    void boundsLongBodies() {
        String body = "x".repeat(5000);
        assertTrue(Redaction.excerpt(body, 100).length() <= 101);
    }
}
