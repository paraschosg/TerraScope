package com.terrascope.web;

import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.HttpSource;
import com.terrascope.model.web.WebHeader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Turns a raw request and response into a stored {@link HttpExchange}: credential headers and
 * password fields are redacted here, the body excerpt is bounded and gzip/deflate bodies are
 * decompressed so the passive rules read the real text. Redaction happens at creation, so nothing
 * downstream ever sees a secret.
 */
final class ExchangeFactory {

    static final int MAX_BODY_CHARS = 16_384;

    private ExchangeFactory() {
    }

    static HttpExchange success(HttpSource source, String method, String url,
                                List<WebHeader> requestHeaders, byte[] requestBody,
                                int status, String reason, List<WebHeader> responseHeaders, byte[] responseBody,
                                Instant startedAt, Duration duration, HttpExchange.TlsDetails tls) {
        String reqContentType = HttpIo.header(requestHeaders, "Content-Type");
        String respContentType = HttpIo.header(responseHeaders, "Content-Type");
        String decoded = decode(responseBody, HttpIo.header(responseHeaders, "Content-Encoding"), respContentType);
        return new HttpExchange(
                UUID.randomUUID().toString(), source, method, stripFragment(url),
                Redaction.headers(requestHeaders),
                Redaction.body(bodyText(requestBody, reqContentType), reqContentType, MAX_BODY_CHARS),
                status, reason,
                Redaction.headers(responseHeaders),
                Redaction.excerpt(decoded, MAX_BODY_CHARS),
                respContentType, responseBody == null ? 0 : responseBody.length,
                startedAt, duration, tls, "");
    }

    static HttpExchange failure(HttpSource source, String method, String url, List<WebHeader> requestHeaders,
                                Instant startedAt, Duration duration, String error) {
        return new HttpExchange(UUID.randomUUID().toString(), source, method, stripFragment(url),
                Redaction.headers(requestHeaders), "", 0, "", List.of(), "", "", 0,
                startedAt, duration, null, error);
    }

    private static String bodyText(byte[] body, String contentType) {
        if (body == null || body.length == 0 || !isTextLike(contentType)) {
            return "";
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    private static String decode(byte[] body, String encoding, String contentType) {
        if (body == null || body.length == 0) {
            return "";
        }
        if (!isTextLike(contentType)) {
            return "";
        }
        byte[] bytes = body;
        String enc = encoding == null ? "" : encoding.toLowerCase(java.util.Locale.ROOT);
        try {
            if (enc.contains("gzip")) {
                bytes = new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
            } else if (enc.contains("deflate")) {
                bytes = new InflaterInputStream(new ByteArrayInputStream(body)).readAllBytes();
            }
        } catch (IOException notCompressed) {
            bytes = body;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static boolean isTextLike(String contentType) {
        if (contentType == null) {
            return false;
        }
        String ct = contentType.toLowerCase(java.util.Locale.ROOT);
        return ct.isEmpty() || ct.contains("text/") || ct.contains("html") || ct.contains("json")
                || ct.contains("xml") || ct.contains("javascript") || ct.contains("x-www-form-urlencoded");
    }

    private static String stripFragment(String url) {
        int hash = url.indexOf('#');
        return hash >= 0 ? url.substring(0, hash) : url;
    }
}
