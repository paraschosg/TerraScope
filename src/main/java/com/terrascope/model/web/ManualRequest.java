package com.terrascope.model.web;

import java.util.List;
import java.util.Objects;

/**
 * A request the user composes or edits in the manual request viewer and sends again. The service
 * sends it only when its URL is in the session scope.
 *
 * @param method  HTTP method, e.g. {@code GET}
 * @param url     absolute URL
 * @param headers request headers to send
 * @param body    request body, or empty
 */
public record ManualRequest(String method, String url, List<WebHeader> headers, String body) {

    public ManualRequest {
        Objects.requireNonNull(url, "url");
        method = method == null || method.isBlank() ? "GET" : method.toUpperCase(java.util.Locale.ROOT);
        headers = List.copyOf(headers == null ? List.of() : headers);
        body = body == null ? "" : body;
    }

    public static ManualRequest get(String url) {
        return new ManualRequest("GET", url, List.of(), "");
    }
}
