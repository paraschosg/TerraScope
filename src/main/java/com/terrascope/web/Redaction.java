package com.terrascope.web;

import com.terrascope.model.web.WebHeader;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Removes obvious secrets before an exchange is stored or shown: credential headers are replaced by
 * a marker, and password-like fields in a form-encoded request body are masked. Redaction is on by
 * default and applied at the point an exchange is created, so stored evidence and reports never
 * carry credentials.
 */
public final class Redaction {

    private static final Pattern PASSWORD_FIELD =
            Pattern.compile("(?i)(^|&)([^=&]*(?:password|passwd|pwd|secret|token|apikey|api_key)[^=&]*)=([^&]*)");

    private Redaction() {
    }

    /** Each header with credential values replaced by a marker. */
    public static List<WebHeader> headers(List<WebHeader> headers) {
        List<WebHeader> out = new ArrayList<>(headers.size());
        for (WebHeader header : headers) {
            out.add(header.redacted());
        }
        return out;
    }

    /**
     * Masks password-like values in a form-url-encoded body and bounds its length. Non-form bodies
     * are only bounded. {@code maxChars} caps the excerpt.
     */
    public static String body(String body, String contentType, int maxChars) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        String out = body;
        String ct = contentType == null ? "" : contentType.toLowerCase(java.util.Locale.ROOT);
        if (ct.contains("application/x-www-form-urlencoded") || looksFormEncoded(body)) {
            out = PASSWORD_FIELD.matcher(body).replaceAll("$1$2=<redacted>");
        }
        if (out.length() > maxChars) {
            out = out.substring(0, maxChars) + "…";
        }
        return out;
    }

    /** Bounds a response body excerpt to {@code maxChars} without altering content. */
    public static String excerpt(String body, int maxChars) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        return body.length() > maxChars ? body.substring(0, maxChars) + "…" : body;
    }

    private static boolean looksFormEncoded(String body) {
        return body.indexOf('=') >= 0 && !body.contains("\n") && !body.stripLeading().startsWith("{");
    }
}
