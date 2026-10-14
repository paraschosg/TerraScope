package com.terrascope.ids.rules;

/** Where a content or pcre match looks: the raw payload, or a part of a decoded protocol. */
public enum Buffer {
    PAYLOAD,
    HTTP_URI,
    HTTP_HOST,
    HTTP_METHOD,
    HTTP_USER_AGENT,
    HTTP_HEADER,
    HTTP_COOKIE,
    HTTP_REQUEST_LINE,
    HTTP_STAT_CODE,
    /** The body of an HTTP response in the packet ({@code file_data}, {@code http.response_body}). */
    FILE_DATA,
    DNS_QUERY,
    TLS_SNI
}
