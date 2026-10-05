package com.terrascope.model.web;

import java.util.List;

/**
 * A form discovered on a page. The spider never submits it; it is recorded so the user can see
 * where input is accepted and so the passive checks can flag insecure forms.
 *
 * @param method     HTTP method, upper-case, e.g. {@code GET} or {@code POST}
 * @param action     resolved action URL
 * @param fields     input field names in document order
 * @param overHttp   true when the form submits over plain http
 * @param hasPassword true when the form contains a password field
 */
public record WebForm(String method, String action, List<String> fields, boolean overHttp, boolean hasPassword) {

    public WebForm {
        method = method == null ? "GET" : method.toUpperCase(java.util.Locale.ROOT);
        action = action == null ? "" : action;
        fields = List.copyOf(fields);
    }
}
