package com.terrascope.ids.packet;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Decodes a captured frame into a {@link Packet}: Ethernet (with VLAN tags), Windows loopback and raw
 * IP framing; ARP; IPv4 and IPv6 (skipping extension headers); TCP, UDP, ICMP; and the application
 * fields rules use: DNS, DHCP, HTTP request and response heads, the TLS ClientHello's server name.
 * Never throws on malformed input: whatever could be decoded before the damage is kept.
 */
public final class Decoder {

    public enum Link { AUTO, ETHERNET, LOOPBACK, RAW }

    private static final String[] METHODS = {"GET ", "POST ", "PUT ", "HEAD ", "DELETE ", "OPTIONS ", "PATCH ",
            "CONNECT ", "TRACE "};

    private Decoder() {
    }

    public static Packet decode(byte[] data, long timeNanos, Link link) {
        Packet p = new Packet();
        p.data = data;
        p.timeNanos = timeNanos;
        try {
            Link kind = link == Link.AUTO ? guess(data) : link;
            switch (kind) {
                case LOOPBACK -> {
                    long family = u32le(data, 0);
                    if (family == 2) {
                        ipv4(p, 4);
                    } else if (family == 23 || family == 24 || family == 28 || family == 30 || family == 10) {
                        ipv6(p, 4);
                    }
                }
                case RAW -> network(p, 0);
                default -> ethernet(p);
            }
        } catch (RuntimeException e) {
            // Truncated or hostile: keep what was decoded.
        }
        return p;
    }

    /** Windows loopback captures start with a little-endian address family; Ethernet with two MACs. */
    static Link guess(byte[] d) {
        if (d.length >= 4 && d[1] == 0 && d[2] == 0 && d[3] == 0 && (d[0] == 2 || d[0] == 23 || d[0] == 24
                || d[0] == 28 || d[0] == 30)) {
            return Link.LOOPBACK;
        }
        if (d.length >= 14) {
            int type = u16(d, 12);
            if (type == 0x0800 || type == 0x86DD || type == 0x0806 || type == 0x8100 || type == 0x88A8 || type <= 1500) {
                return Link.ETHERNET;
            }
        }
        if (d.length >= 1 && ((d[0] & 0xF0) == 0x40 || (d[0] & 0xF0) == 0x60)) {
            return Link.RAW;
        }
        return Link.ETHERNET;
    }

    private static void ethernet(Packet p) {
        byte[] d = p.data;
        if (d.length < 14) {
            return;
        }
        p.destinationMac = mac(d, 0);
        p.sourceMac = mac(d, 6);
        int offset = 12;
        int type = u16(d, offset);
        while ((type == 0x8100 || type == 0x88A8) && offset + 6 <= d.length) {
            offset += 4;
            type = u16(d, offset);
        }
        p.etherType = type;
        offset += 2;
        if (type == 0x0806) {
            arp(p, offset);
        } else if (type == 0x0800) {
            ipv4(p, offset);
        } else if (type == 0x86DD) {
            ipv6(p, offset);
        }
    }

    private static void network(Packet p, int offset) {
        int version = (p.data[offset] & 0xF0) >> 4;
        if (version == 4) {
            ipv4(p, offset);
        } else if (version == 6) {
            ipv6(p, offset);
        }
    }

    private static void arp(Packet p, int o) {
        byte[] d = p.data;
        if (o + 28 > d.length || u16(d, o) != 1 || u16(d, o + 2) != 0x0800 || (d[o + 4] & 0xFF) != 6
                || (d[o + 5] & 0xFF) != 4) {
            return;
        }
        p.arpOperation = u16(d, o + 6);
        p.arpSenderMac = mac(d, o + 8);
        p.arpSenderIp = ipv4(d, o + 14);
        p.arpTargetMac = mac(d, o + 18);
        p.arpTargetIp = ipv4(d, o + 24);
        p.source = p.arpSenderIp;
        p.destination = p.arpTargetIp;
    }

    private static void ipv4(Packet p, int o) {
        byte[] d = p.data;
        if (o + 20 > d.length || (d[o] & 0xF0) != 0x40) {
            return;
        }
        int headerLength = (d[o] & 0x0F) * 4;
        int total = u16(d, o + 2);
        if (headerLength < 20) {
            return;
        }
        p.ipVersion = 4;
        p.ttl = d[o + 8] & 0xFF;
        p.protocol = d[o + 9] & 0xFF;
        p.source = ipv4(d, o + 12);
        p.destination = ipv4(d, o + 16);
        p.sourceBytes = java.util.Arrays.copyOfRange(d, o + 12, o + 16);
        p.destinationBytes = java.util.Arrays.copyOfRange(d, o + 16, o + 20);
        int fragmentField = u16(d, o + 6);
        p.fragment = (fragmentField & 0x1FFF) != 0;
        int end = Math.min(d.length, total >= headerLength ? o + total : d.length);
        if (!p.fragment) {
            transport(p, o + headerLength, end);
        }
    }

    private static void ipv6(Packet p, int o) {
        byte[] d = p.data;
        if (o + 40 > d.length || (d[o] & 0xF0) != 0x60) {
            return;
        }
        p.ipVersion = 6;
        int payload = u16(d, o + 4);
        int next = d[o + 6] & 0xFF;
        p.ttl = d[o + 7] & 0xFF;
        p.source = ipv6(d, o + 8);
        p.destination = ipv6(d, o + 24);
        p.sourceBytes = java.util.Arrays.copyOfRange(d, o + 8, o + 24);
        p.destinationBytes = java.util.Arrays.copyOfRange(d, o + 24, o + 40);
        int end = Math.min(d.length, o + 40 + payload);
        int at = o + 40;
        for (int hops = 0; hops < 8; hops++) {
            if (next == 0 || next == 43 || next == 60) {
                if (at + 2 > end) {
                    return;
                }
                next = d[at] & 0xFF;
                at += ((d[at + 1] & 0xFF) + 1) * 8;
            } else if (next == 44) {
                if (at + 8 > end) {
                    return;
                }
                int offsetField = u16(d, at + 2);
                p.fragment = (offsetField & 0xFFF8) != 0;
                next = d[at] & 0xFF;
                at += 8;
            } else {
                break;
            }
        }
        p.protocol = next;
        if (!p.fragment) {
            transport(p, at, end);
        }
    }

    private static void transport(Packet p, int o, int end) {
        byte[] d = p.data;
        switch (p.protocol) {
            case Packet.TCP -> {
                if (o + 20 > end) {
                    return;
                }
                p.sourcePort = u16(d, o);
                p.destinationPort = u16(d, o + 2);
                p.tcpSeq = u32(d, o + 4);
                int headerLength = ((d[o + 12] & 0xF0) >> 4) * 4;
                p.tcpFlags = d[o + 13] & 0xFF;
                if (headerLength < 20) {
                    return;
                }
                payload(p, o + headerLength, end);
                application(p, true);
            }
            case Packet.UDP -> {
                if (o + 8 > end) {
                    return;
                }
                p.sourcePort = u16(d, o);
                p.destinationPort = u16(d, o + 2);
                int length = u16(d, o + 4);
                payload(p, o + 8, length >= 8 ? Math.min(end, o + length) : end);
                application(p, false);
            }
            case Packet.ICMP, Packet.ICMPV6 -> {
                if (o + 4 > end) {
                    return;
                }
                p.icmpType = d[o] & 0xFF;
                p.icmpCode = d[o + 1] & 0xFF;
                payload(p, Math.min(end, o + 8), end);
            }
            default -> payload(p, o, end);
        }
    }

    private static void payload(Packet p, int from, int end) {
        p.payloadOffset = from;
        p.payloadLength = Math.max(0, Math.min(end, p.data.length) - from);
    }

    private static void application(Packet p, boolean tcp) {
        if (p.payloadLength <= 0) {
            return;
        }
        int s = p.sourcePort;
        int t = p.destinationPort;
        if (!tcp && (s == 53 || t == 53 || s == 5355 || t == 5355 || s == 5353 || t == 5353)) {
            dns(p, p.payloadOffset, p.payloadOffset + p.payloadLength);
        } else if (tcp && (s == 53 || t == 53) && p.payloadLength > 2) {
            dns(p, p.payloadOffset + 2, p.payloadOffset + p.payloadLength);
        } else if (!tcp && (s == 67 || t == 67 || s == 68 || t == 68)) {
            dhcp(p, p.payloadOffset, p.payloadOffset + p.payloadLength);
        }
        if (tcp) {
            http(p);
            tls(p);
        }
    }

    // DNS -------------------------------------------------------------------------------------

    private static void dns(Packet p, int o, int end) {
        byte[] d = p.data;
        if (o + 12 > end) {
            return;
        }
        int flags = u16(d, o + 2);
        int questions = u16(d, o + 4);
        int answers = u16(d, o + 6);
        if (questions == 0 || questions > 16 || ((flags >> 11) & 0xF) > 5) {
            return;
        }
        p.dns = true;
        p.dnsId = u16(d, o);
        p.dnsResponse = (flags & 0x8000) != 0;
        p.dnsRcode = flags & 0xF;
        int[] at = {o + 12};
        String name = name(d, o, end, at);
        if (name == null) {
            return;
        }
        p.dnsQuery = name.toLowerCase(Locale.ROOT);
        at[0] += 4;
        for (int q = 1; q < questions && at[0] < end; q++) {
            if (name(d, o, end, at) == null) {
                return;
            }
            at[0] += 4;
        }
        for (int a = 0; a < answers && a < 32 && at[0] < end; a++) {
            if (name(d, o, end, at) == null || at[0] + 10 > end) {
                return;
            }
            int type = u16(d, at[0]);
            int length = u16(d, at[0] + 8);
            int data = at[0] + 10;
            if (data + length > end) {
                return;
            }
            if (type == 1 && length == 4) {
                p.dnsAnswers.add(ipv4(d, data));
            } else if (type == 28 && length == 16) {
                p.dnsAnswers.add(ipv6(d, data));
            }
            at[0] = data + length;
        }
    }

    /** A DNS name at {@code at[0]} with compression; advances {@code at[0]} past it. Null when broken. */
    static String name(byte[] d, int message, int end, int[] at) {
        StringBuilder out = new StringBuilder();
        int position = at[0];
        boolean jumped = false;
        for (int steps = 0; steps < 128; steps++) {
            if (position >= end) {
                return null;
            }
            int length = d[position] & 0xFF;
            if (length == 0) {
                if (!jumped) {
                    at[0] = position + 1;
                }
                return out.toString();
            }
            if ((length & 0xC0) == 0xC0) {
                if (position + 1 >= end) {
                    return null;
                }
                int pointer = message + (((length & 0x3F) << 8) | (d[position + 1] & 0xFF));
                if (!jumped) {
                    at[0] = position + 2;
                }
                jumped = true;
                if (pointer >= position || pointer < message) {
                    return null;
                }
                position = pointer;
                continue;
            }
            if (length > 63 || position + 1 + length > end) {
                return null;
            }
            if (!out.isEmpty()) {
                out.append('.');
            }
            out.append(new String(d, position + 1, length, StandardCharsets.ISO_8859_1));
            position += 1 + length;
            if (out.length() > 255) {
                return null;
            }
        }
        return null;
    }

    // DHCP ------------------------------------------------------------------------------------

    private static void dhcp(Packet p, int o, int end) {
        byte[] d = p.data;
        if (o + 240 > end || u32(d, o + 236) != 0x63825363L) {
            return;
        }
        p.dhcpOffered = ipv4(d, o + 16);
        p.dhcpClientMac = mac(d, o + 28);
        int at = o + 240;
        while (at < end) {
            int option = d[at] & 0xFF;
            if (option == 255) {
                break;
            }
            if (option == 0) {
                at++;
                continue;
            }
            if (at + 1 >= end) {
                break;
            }
            int length = d[at + 1] & 0xFF;
            int value = at + 2;
            if (value + length > end) {
                break;
            }
            if (option == 53 && length >= 1) {
                p.dhcpType = d[value] & 0xFF;
            } else if (option == 54 && length == 4) {
                p.dhcpServerId = ipv4(d, value);
            }
            at = value + length;
        }
    }

    // HTTP ------------------------------------------------------------------------------------

    private static void http(Packet p) {
        byte[] d = p.data;
        int o = p.payloadOffset;
        int end = o + p.payloadLength;
        boolean request = false;
        for (String method : METHODS) {
            if (startsWith(d, o, end, method)) {
                request = true;
                break;
            }
        }
        boolean response = startsWith(d, o, end, "HTTP/1.");
        if (!request && !response) {
            return;
        }
        int lineEnd = indexOf(d, o, end, (byte) '\r', (byte) '\n');
        if (lineEnd < 0) {
            lineEnd = end;
        }
        String line = new String(d, o, lineEnd - o, StandardCharsets.ISO_8859_1);
        int headersStart = Math.min(end, lineEnd + 2);
        int headersEnd = indexOf(d, headersStart, end, (byte) '\r', (byte) '\n', (byte) '\r', (byte) '\n');
        if (headersEnd < 0) {
            headersEnd = end;
        } else {
            headersEnd += 2;
        }
        byte[] headers = new byte[Math.max(0, headersEnd - headersStart)];
        System.arraycopy(d, headersStart, headers, 0, headers.length);
        p.httpHeaders = headers;
        if (response) {
            p.httpResponse = true;
            return;
        }
        String[] parts = line.split(" ");
        p.httpMethod = parts[0];
        p.httpUri = parts.length > 1 ? parts[1] : "";
        for (String header : new String(headers, StandardCharsets.ISO_8859_1).split("\r\n")) {
            int colon = header.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = header.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = header.substring(colon + 1).strip();
            if (key.equals("host")) {
                p.httpHost = value.toLowerCase(Locale.ROOT);
            } else if (key.equals("user-agent")) {
                p.httpUserAgent = value;
            }
        }
    }

    // TLS -------------------------------------------------------------------------------------

    private static void tls(Packet p) {
        byte[] d = p.data;
        int o = p.payloadOffset;
        int end = o + p.payloadLength;
        if (o + 9 > end || d[o] != 0x16 || d[o + 1] != 0x03 || d[o + 5] != 0x01) {
            return;
        }
        p.tlsClientHello = true;
        int at = o + 9;
        if (at + 2 > end) {
            return;
        }
        p.tlsClientVersion = u16(d, at);
        at += 2 + 32;
        if (at + 1 > end) {
            return;
        }
        at += 1 + (d[at] & 0xFF);
        if (at + 2 > end) {
            return;
        }
        at += 2 + u16(d, at);
        if (at + 1 > end) {
            return;
        }
        at += 1 + (d[at] & 0xFF);
        if (at + 2 > end) {
            return;
        }
        int extensionsEnd = Math.min(end, at + 2 + u16(d, at));
        at += 2;
        while (at + 4 <= extensionsEnd) {
            int type = u16(d, at);
            int length = u16(d, at + 2);
            int value = at + 4;
            if (type == 0 && value + 5 <= extensionsEnd && value + length <= extensionsEnd) {
                int nameLength = u16(d, value + 3);
                if (d[value + 2] == 0 && value + 5 + nameLength <= extensionsEnd) {
                    p.tlsSni = new String(d, value + 5, nameLength, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
                }
                return;
            }
            at = value + length;
        }
    }

    // Bytes -----------------------------------------------------------------------------------

    static int u16(byte[] d, int o) {
        return ((d[o] & 0xFF) << 8) | (d[o + 1] & 0xFF);
    }

    static long u32(byte[] d, int o) {
        return ((long) (d[o] & 0xFF) << 24) | ((d[o + 1] & 0xFF) << 16) | ((d[o + 2] & 0xFF) << 8) | (d[o + 3] & 0xFF);
    }

    static long u32le(byte[] d, int o) {
        return (d[o] & 0xFF) | ((d[o + 1] & 0xFF) << 8) | ((d[o + 2] & 0xFF) << 16) | ((long) (d[o + 3] & 0xFF) << 24);
    }

    static String mac(byte[] d, int o) {
        StringBuilder out = new StringBuilder(17);
        for (int i = 0; i < 6; i++) {
            if (i > 0) {
                out.append(':');
            }
            out.append(Character.toUpperCase(Character.forDigit((d[o + i] >> 4) & 0xF, 16)))
                    .append(Character.toUpperCase(Character.forDigit(d[o + i] & 0xF, 16)));
        }
        return out.toString();
    }

    static String ipv4(byte[] d, int o) {
        return (d[o] & 0xFF) + "." + (d[o + 1] & 0xFF) + "." + (d[o + 2] & 0xFF) + "." + (d[o + 3] & 0xFF);
    }

    /** RFC 5952 text: lower case, longest run of zero groups shortened. */
    static String ipv6(byte[] d, int o) {
        int[] groups = new int[8];
        for (int i = 0; i < 8; i++) {
            groups[i] = u16(d, o + i * 2);
        }
        int bestStart = -1;
        int bestLength = 1;
        for (int i = 0; i < 8; ) {
            if (groups[i] != 0) {
                i++;
                continue;
            }
            int j = i;
            while (j < 8 && groups[j] == 0) {
                j++;
            }
            if (j - i > bestLength) {
                bestStart = i;
                bestLength = j - i;
            }
            i = j;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                out.append("::");
                i += bestLength - 1;
                continue;
            }
            if (!out.isEmpty() && out.charAt(out.length() - 1) != ':') {
                out.append(':');
            }
            out.append(Integer.toHexString(groups[i]));
        }
        return out.toString();
    }

    private static boolean startsWith(byte[] d, int o, int end, String text) {
        if (o + text.length() > end) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (d[o + i] != (byte) text.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(byte[] d, int from, int end, byte... needle) {
        outer:
        for (int i = from; i + needle.length <= end; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (d[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
