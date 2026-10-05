package com.terrascope.model.web;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One request and the response it drew, as observed by the proxy, the spider or the manual
 * resender. Header values of credential headers are already redacted (see {@link WebHeader}); the
 * body excerpts are bounded and have obvious secrets removed before the exchange is created.
 *
 * @param id              unique within a review session
 * @param source          who made the request
 * @param method          request method, upper-case
 * @param url             absolute request URL (query kept, fragment dropped)
 * @param requestHeaders  request headers in order, secrets redacted
 * @param requestBody     bounded request body excerpt, secrets redacted; empty when none
 * @param status          response status code, or 0 when the request failed before a response
 * @param reason          response reason phrase; may be empty
 * @param responseHeaders response headers in order, secrets redacted
 * @param responseBody    bounded response body excerpt; empty when none
 * @param contentType     response {@code Content-Type}, or empty
 * @param responseBytes   total response body length in bytes, best effort
 * @param startedAt       when the request was sent
 * @param duration        time until the response was complete
 * @param tls             the TLS handshake of an https exchange, when inspected
 * @param error           why the request failed, when {@link #status()} is 0; empty otherwise
 */
public record HttpExchange(
        String id,
        HttpSource source,
        String method,
        String url,
        List<WebHeader> requestHeaders,
        String requestBody,
        int status,
        String reason,
        List<WebHeader> responseHeaders,
        String responseBody,
        String contentType,
        long responseBytes,
        Instant startedAt,
        Duration duration,
        TlsDetails tls,
        String error) {

    public HttpExchange {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(source, "source");
        requestHeaders = List.copyOf(requestHeaders);
        responseHeaders = List.copyOf(responseHeaders);
        method = method == null ? "GET" : method;
        url = url == null ? "" : url;
        requestBody = requestBody == null ? "" : requestBody;
        responseBody = responseBody == null ? "" : responseBody;
        contentType = contentType == null ? "" : contentType;
        reason = reason == null ? "" : reason;
        error = error == null ? "" : error;
    }

    /** The first response header with this name, case-insensitive. */
    public Optional<String> responseHeader(String name) {
        return headerValue(responseHeaders, name);
    }

    /** The first request header with this name, case-insensitive. */
    public Optional<String> requestHeader(String name) {
        return headerValue(requestHeaders, name);
    }

    /** All response headers with this name, case-insensitive, in order. */
    public List<String> responseHeaders(String name) {
        return responseHeaders.stream()
                .filter(h -> h.name().equalsIgnoreCase(name))
                .map(WebHeader::value)
                .toList();
    }

    public Optional<TlsDetails> tlsDetails() {
        return Optional.ofNullable(tls);
    }

    public boolean https() {
        return url.regionMatches(true, 0, "https://", 0, 8);
    }

    public boolean failed() {
        return status == 0;
    }

    private static Optional<String> headerValue(List<WebHeader> headers, String name) {
        return headers.stream()
                .filter(h -> h.name().equalsIgnoreCase(name))
                .map(WebHeader::value)
                .findFirst();
    }

    /**
     * What the TLS handshake of an https exchange revealed, read for inspection only.
     *
     * @param protocol      negotiated protocol, e.g. {@code TLSv1.3}
     * @param cipherSuite   negotiated cipher suite
     * @param subject       leaf certificate subject
     * @param issuer        leaf certificate issuer
     * @param notAfter      leaf certificate expiry
     * @param selfSigned    true when subject equals issuer
     * @param expired       true when the certificate is outside its validity window
     * @param trusted       true when the JDK default trust manager accepted the chain
     */
    public record TlsDetails(
            String protocol,
            String cipherSuite,
            String subject,
            String issuer,
            Instant notAfter,
            boolean selfSigned,
            boolean expired,
            boolean trusted) {
    }
}
