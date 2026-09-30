package com.terrascope.capture.dissect;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The start line and the header lines of an HTTP/1.x message, as far as they are in one packet.
 * SSDP uses the same text format over UDP.
 */
final class HttpHead {

    /**
     * One "Name: value" line.
     *
     * @param length bytes of the line including its line break
     */
    record Header(int offset, int length, String name, String value) {
    }

    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "DELETE", "CONNECT",
            "OPTIONS", "TRACE", "PATCH", "M-SEARCH", "NOTIFY", "SUBSCRIBE", "UNSUBSCRIBE");
    private static final int LONGEST_METHOD = 11;
    private static final int LONGEST_LINE = 8192;
    private static final int MAX_HEADERS = 128;

    private final int offset;
    private final int startLineLength;
    private final boolean request;
    private final String method;
    private final String target;
    private final String version;
    private final int status;
    private final String reason;
    private final List<Header> headers = new ArrayList<>();
    private int bodyOffset = -1;
    private int parsedEnd;

    private HttpHead(int offset, int startLineLength, String method, String target, String version) {
        this.offset = offset;
        this.startLineLength = startLineLength;
        this.request = true;
        this.method = method;
        this.target = target;
        this.version = version;
        this.status = -1;
        this.reason = "";
    }

    private HttpHead(int offset, int startLineLength, String version, int status, String reason) {
        this.offset = offset;
        this.startLineLength = startLineLength;
        this.request = false;
        this.method = "";
        this.target = "";
        this.version = version;
        this.status = status;
        this.reason = reason;
    }

    /** The head of the message that starts at {@code offset}; empty when the bytes are not HTTP. */
    static Optional<HttpHead> parse(Octets bytes, int offset, int end) {
        int first = bytes.u8(offset);
        if (first < 'A' || first > 'Z') {
            return Optional.empty();
        }
        int lineEnd = bytes.indexOf('\n', offset, Math.min(end, offset + LONGEST_LINE));
        if (lineEnd < 0) {
            return Optional.empty();
        }
        String line = text(bytes, offset, lineEnd);
        HttpHead head = line.startsWith("HTTP/1.")
                ? statusLine(line, offset, lineEnd + 1 - offset)
                : requestLine(line, offset, lineEnd + 1 - offset);
        if (head == null) {
            return Optional.empty();
        }
        head.readHeaders(bytes, lineEnd + 1, end);
        return Optional.of(head);
    }

    /** The line in {@code [from, lineFeed)} without the carriage return that may precede the line feed. */
    private static String text(Octets bytes, int from, int lineFeed) {
        int length = lineFeed - from;
        if (length > 0 && bytes.u8(lineFeed - 1) == '\r') {
            length--;
        }
        return bytes.ascii(from, length);
    }

    private static HttpHead requestLine(String line, int offset, int length) {
        int firstSpace = line.indexOf(' ');
        int lastSpace = line.lastIndexOf(' ');
        if (firstSpace <= 0 || firstSpace > LONGEST_METHOD || lastSpace <= firstSpace + 1) {
            return null;
        }
        String method = line.substring(0, firstSpace);
        String version = line.substring(lastSpace + 1);
        if (!METHODS.contains(method) || !version.startsWith("HTTP/1.") || version.length() != 8) {
            return null;
        }
        return new HttpHead(offset, length, method, line.substring(firstSpace + 1, lastSpace), version);
    }

    private static HttpHead statusLine(String line, int offset, int length) {
        if (line.length() < 12 || line.charAt(8) != ' ') {
            return null;
        }
        int status = 0;
        for (int i = 9; i < 12; i++) {
            int digit = line.charAt(i) - '0';
            if (digit < 0 || digit > 9) {
                return null;
            }
            status = status * 10 + digit;
        }
        if (line.length() > 12 && line.charAt(12) != ' ') {
            return null;
        }
        return new HttpHead(offset, length, line.substring(0, 8), status,
                line.length() > 13 ? line.substring(13) : "");
    }

    private void readHeaders(Octets bytes, int from, int end) {
        int cursor = from;
        parsedEnd = from;
        while (cursor < end && headers.size() < MAX_HEADERS) {
            int lineEnd = bytes.indexOf('\n', cursor, Math.min(end, cursor + LONGEST_LINE));
            if (lineEnd < 0) {
                return;
            }
            String line = text(bytes, cursor, lineEnd);
            if (line.isEmpty()) {
                bodyOffset = lineEnd + 1;
                parsedEnd = bodyOffset;
                return;
            }
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.add(new Header(cursor, lineEnd + 1 - cursor, line.substring(0, colon).trim(),
                        line.substring(colon + 1).trim()));
            }
            cursor = lineEnd + 1;
            parsedEnd = cursor;
        }
    }

    int offset() {
        return offset;
    }

    /** Bytes of the start line including its line break. */
    int startLineLength() {
        return startLineLength;
    }

    boolean request() {
        return request;
    }

    String method() {
        return method;
    }

    String target() {
        return target;
    }

    String version() {
        return version;
    }

    /** The status code of a response; -1 for a request. */
    int status() {
        return status;
    }

    String reason() {
        return reason;
    }

    List<Header> headers() {
        return headers;
    }

    /** True when the empty line that ends the head is in this packet. */
    boolean complete() {
        return bodyOffset >= 0;
    }

    /** First byte behind the head, or -1 when the head goes on in a later packet. */
    int bodyOffset() {
        return bodyOffset;
    }

    /** Position behind the last line that was read. */
    int parsedEnd() {
        return parsedEnd;
    }

    /** The value of the first header with this name, compared without regard to case. */
    Optional<String> header(String name) {
        for (Header header : headers) {
            if (header.name().equalsIgnoreCase(name)) {
                return Optional.of(header.value());
            }
        }
        return Optional.empty();
    }

    String startLine() {
        return request
                ? method + " " + target + " " + version
                : version + " " + status + (reason.isEmpty() ? "" : " " + reason);
    }

    /** The media type of the body without its parameters, e.g. "text/html"; empty when not stated. */
    String mediaType() {
        String value = header("Content-Type").orElse("");
        int semicolon = value.indexOf(';');
        return (semicolon < 0 ? value : value.substring(0, semicolon)).trim().toLowerCase(Locale.ROOT);
    }
}
