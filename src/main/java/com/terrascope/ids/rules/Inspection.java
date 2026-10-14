package com.terrascope.ids.rules;

import com.terrascope.ids.packet.Packet;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * One packet under inspection: the decoded packet, its flow position, and the buffers rules look
 * at, made on first use. Not thread-safe.
 */
public final class Inspection {

    private static final byte[] NONE = new byte[0];

    final Packet packet;
    final FlowTable.Position position;
    private final Map<Buffer, byte[]> buffers = new EnumMap<>(Buffer.class);
    /** Where the last successful content match of a rule began, for evidence. */
    int evidenceAt = -1;
    Buffer evidenceBuffer;

    public Inspection(Packet packet, FlowTable.Position position) {
        this.packet = packet;
        this.position = position;
    }

    public Packet packet() {
        return packet;
    }

    /** Clears the evidence position before the next rule is checked. */
    public void evidenceReset() {
        evidenceAt = -1;
        evidenceBuffer = null;
    }

    /** Where the matching rule's first content began, or -1. */
    public int evidenceAt() {
        return evidenceAt;
    }

    /** The buffer of that content, or null (a rule without content). */
    public Buffer evidenceBuffer() {
        return evidenceBuffer;
    }

    /** The buffer, or null when the packet has none (an HTTP buffer of a non-HTTP packet). */
    public byte[] buffer(Buffer buffer) {
        if (buffers.containsKey(buffer)) {
            byte[] b = buffers.get(buffer);
            return b == NONE ? null : b;
        }
        byte[] made = make(buffer);
        buffers.put(buffer, made == null ? NONE : made);
        return made;
    }

    private byte[] make(Buffer buffer) {
        Packet p = packet;
        return switch (buffer) {
            case PAYLOAD -> p.payload();
            case HTTP_URI -> latin1(p.httpUri);
            case HTTP_HOST -> latin1(p.httpHost);
            case HTTP_METHOD -> latin1(p.httpMethod);
            case HTTP_USER_AGENT -> latin1(p.httpUserAgent);
            case HTTP_HEADER -> p.httpHeaders;
            case HTTP_COOKIE -> latin1(header("cookie"));
            case HTTP_REQUEST_LINE -> p.httpMethod == null ? null : firstLine();
            case HTTP_STAT_CODE -> p.httpResponse ? statusCode() : null;
            case FILE_DATA -> p.httpResponse ? body() : null;
            case DNS_QUERY -> latin1(p.dnsQuery);
            case TLS_SNI -> latin1(p.tlsSni);
        };
    }

    private String header(String name) {
        if (packet.httpHeaders == null) {
            return null;
        }
        for (String line : new String(packet.httpHeaders, StandardCharsets.ISO_8859_1).split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).strip().toLowerCase(Locale.ROOT).equals(name)) {
                return line.substring(colon + 1).strip();
            }
        }
        return null;
    }

    private byte[] firstLine() {
        byte[] payload = buffer(Buffer.PAYLOAD);
        int end = indexOf(payload, (byte) '\r', (byte) '\n');
        byte[] out = new byte[end < 0 ? payload.length : end];
        System.arraycopy(payload, 0, out, 0, out.length);
        return out;
    }

    private byte[] statusCode() {
        byte[] line = firstLine();
        String text = new String(line, StandardCharsets.ISO_8859_1);
        String[] parts = text.split(" ");
        return parts.length > 1 ? latin1(parts[1]) : null;
    }

    private byte[] body() {
        byte[] payload = buffer(Buffer.PAYLOAD);
        int end = indexOf(payload, (byte) '\r', (byte) '\n', (byte) '\r', (byte) '\n');
        if (end < 0) {
            return null;
        }
        byte[] out = new byte[payload.length - end - 4];
        System.arraycopy(payload, end + 4, out, 0, out.length);
        return out;
    }

    private static int indexOf(byte[] d, byte... needle) {
        outer:
        for (int i = 0; i + needle.length <= d.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (d[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static byte[] latin1(String text) {
        return text == null ? null : text.getBytes(StandardCharsets.ISO_8859_1);
    }
}
