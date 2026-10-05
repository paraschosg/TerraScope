package com.terrascope.web;

import com.terrascope.model.web.WebHeader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal HTTP/1.1 message reading and writing for the intercepting proxy, over raw sockets. Reads
 * the request line, headers and a Content-Length body; writes a complete response. It never
 * interprets a body as anything but bytes and never follows redirects itself.
 */
final class HttpIo {

    record RequestHead(String method, String target, String version, List<WebHeader> headers) {
    }

    private HttpIo() {
    }

    /** Reads one request head (line + headers); returns null at clean end of stream. */
    static RequestHead readRequestHead(InputStream in) throws IOException {
        String line = readLine(in);
        if (line == null || line.isEmpty()) {
            return null;
        }
        String[] parts = line.split(" ", 3);
        if (parts.length < 3) {
            throw new IOException("Malformed request line: " + line);
        }
        return new RequestHead(parts[0], parts[1], parts[2], readHeaders(in));
    }

    static List<WebHeader> readHeaders(InputStream in) throws IOException {
        List<WebHeader> headers = new ArrayList<>();
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            headers.add(new WebHeader(line.substring(0, colon).trim(), line.substring(colon + 1).trim()));
        }
        return headers;
    }

    /** Reads a body of exactly {@code length} bytes, or empty when length is 0. */
    static byte[] readBody(InputStream in, int length) throws IOException {
        if (length <= 0) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(length, 1 << 16));
        byte[] buf = new byte[8192];
        int remaining = length;
        while (remaining > 0) {
            int read = in.read(buf, 0, Math.min(buf.length, remaining));
            if (read < 0) {
                break;
            }
            out.write(buf, 0, read);
            remaining -= read;
        }
        return out.toByteArray();
    }

    static int contentLength(List<WebHeader> headers) {
        for (WebHeader h : headers) {
            if (h.name().equalsIgnoreCase("Content-Length")) {
                try {
                    return Integer.parseInt(h.value().trim());
                } catch (NumberFormatException bad) {
                    return 0;
                }
            }
        }
        return 0;
    }

    static String header(List<WebHeader> headers, String name) {
        for (WebHeader h : headers) {
            if (h.name().equalsIgnoreCase(name)) {
                return h.value();
            }
        }
        return "";
    }

    /** Writes a complete HTTP/1.1 response and closes the message with Connection: close. */
    static void writeResponse(OutputStream out, int status, String reason, List<WebHeader> headers, byte[] body)
            throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason == null ? "" : reason).append("\r\n");
        for (WebHeader h : headers) {
            String name = h.name();
            if (isHopByHop(name) || name.equalsIgnoreCase("Content-Length")) {
                continue;
            }
            sb.append(name).append(": ").append(h.value()).append("\r\n");
        }
        sb.append("Content-Length: ").append(body == null ? 0 : body.length).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (body != null && body.length > 0) {
            out.write(body);
        }
        out.flush();
    }

    static void writeSimple(OutputStream out, int status, String reason, String message) throws IOException {
        byte[] body = (message == null ? "" : message).getBytes(StandardCharsets.UTF_8);
        writeResponse(out, status, reason, List.of(new WebHeader("Content-Type", "text/plain; charset=utf-8")), body);
    }

    static boolean isHopByHop(String name) {
        return switch (name.toLowerCase(java.util.Locale.ROOT)) {
            case "connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailer",
                 "transfer-encoding", "upgrade" -> true;
            default -> false;
        };
    }

    /** Reads a CRLF- or LF-terminated line as ISO-8859-1; null at end of stream before any byte. */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int c;
        boolean any = false;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                buf.write(c);
            }
        }
        if (!any && buf.size() == 0) {
            return null;
        }
        return buf.toString(StandardCharsets.ISO_8859_1);
    }
}
