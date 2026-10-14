package com.terrascope.ids;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Builds Ethernet frames byte by byte for tests (checksums left zero: nothing checks them). */
final class Frames {

    static final String MAC_A = "A4:34:D9:1F:6B:22";
    static final String MAC_B = "DC:39:6F:2A:B1:40";

    private Frames() {
    }

    static byte[] tcp(String src, int sport, String dst, int dport, int flags, String payload) {
        return tcp(src, sport, dst, dport, flags, payload.getBytes(StandardCharsets.ISO_8859_1));
    }

    static byte[] tcp(String src, int sport, String dst, int dport, int flags, byte[] payload) {
        ByteArrayOutputStream l4 = new ByteArrayOutputStream();
        u16(l4, sport);
        u16(l4, dport);
        u32(l4, 1000);
        u32(l4, (flags & 0x10) != 0 ? 2000 : 0);
        l4.write(5 << 4);
        l4.write(flags);
        u16(l4, 65535);
        u16(l4, 0);
        u16(l4, 0);
        l4.writeBytes(payload);
        return ethernet(MAC_A, MAC_B, 0x0800, ipv4(src, dst, 6, l4.toByteArray()));
    }

    static byte[] udp(String src, int sport, String dst, int dport, byte[] payload) {
        ByteArrayOutputStream l4 = new ByteArrayOutputStream();
        u16(l4, sport);
        u16(l4, dport);
        u16(l4, 8 + payload.length);
        u16(l4, 0);
        l4.writeBytes(payload);
        return ethernet(MAC_A, MAC_B, 0x0800, ipv4(src, dst, 17, l4.toByteArray()));
    }

    static byte[] icmp(String src, String dst, int type, int code) {
        byte[] l4 = {(byte) type, (byte) code, 0, 0, 0, 1, 0, 1, 'p', 'i', 'n', 'g'};
        return ethernet(MAC_A, MAC_B, 0x0800, ipv4(src, dst, 1, l4));
    }

    static byte[] arpReply(String senderMac, String senderIp, String targetMac, String targetIp) {
        ByteArrayOutputStream arp = new ByteArrayOutputStream();
        u16(arp, 1);
        u16(arp, 0x0800);
        arp.write(6);
        arp.write(4);
        u16(arp, 2);
        arp.writeBytes(mac(senderMac));
        arp.writeBytes(ip(senderIp));
        arp.writeBytes(mac(targetMac));
        arp.writeBytes(ip(targetIp));
        return ethernet(senderMac, targetMac, 0x0806, arp.toByteArray());
    }

    /** A DHCP OFFER from {@code server} giving {@code offered}. */
    static byte[] dhcpOffer(String server, String offered, String clientMac) {
        byte[] bootp = new byte[240 + 10];
        bootp[0] = 2;
        bootp[1] = 1;
        bootp[2] = 6;
        System.arraycopy(ip(offered), 0, bootp, 16, 4);
        System.arraycopy(mac(clientMac), 0, bootp, 28, 6);
        bootp[236] = 0x63;
        bootp[237] = (byte) 0x82;
        bootp[238] = 0x53;
        bootp[239] = 0x63;
        bootp[240] = 53;
        bootp[241] = 1;
        bootp[242] = 2;
        bootp[243] = 54;
        bootp[244] = 4;
        System.arraycopy(ip(server), 0, bootp, 245, 4);
        bootp[249] = (byte) 255;
        return udp(server, 67, "255.255.255.255", 68, bootp);
    }

    /** A DNS question (or answer, with one A record) for {@code name}. */
    static byte[] dns(String src, int sport, String dst, int dport, int id, String name, boolean response, String answer) {
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        u16(m, id);
        u16(m, response ? 0x8180 : 0x0100);
        u16(m, 1);
        u16(m, response && answer != null ? 1 : 0);
        u16(m, 0);
        u16(m, 0);
        for (String label : name.split("\\.")) {
            m.write(label.length());
            m.writeBytes(label.getBytes(StandardCharsets.ISO_8859_1));
        }
        m.write(0);
        u16(m, 1);
        u16(m, 1);
        if (response && answer != null) {
            u16(m, 0xC00C);
            u16(m, 1);
            u16(m, 1);
            u32(m, 60);
            u16(m, 4);
            m.writeBytes(ip(answer));
        }
        return udp(src, sport, dst, dport, m.toByteArray());
    }

    /** A TLS ClientHello with a server name and the given client version (0x0303 for modern clients). */
    static byte[] clientHello(String src, String dst, String sni, int version) {
        ByteArrayOutputStream ext = new ByteArrayOutputStream();
        byte[] name = sni.getBytes(StandardCharsets.ISO_8859_1);
        u16(ext, 0);
        u16(ext, name.length + 5);
        u16(ext, name.length + 3);
        ext.write(0);
        u16(ext, name.length);
        ext.writeBytes(name);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        u16(body, version);
        body.writeBytes(new byte[32]);
        body.write(0);
        u16(body, 2);
        u16(body, 0x1301);
        body.write(1);
        body.write(0);
        u16(body, ext.size());
        body.writeBytes(ext.toByteArray());
        ByteArrayOutputStream record = new ByteArrayOutputStream();
        record.write(0x16);
        u16(record, 0x0301);
        u16(record, body.size() + 4);
        record.write(1);
        record.write(0);
        u16(record, body.size());
        record.writeBytes(body.toByteArray());
        return tcp(src, 50000, dst, 443, 0x18, record.toByteArray());
    }

    static byte[] ipv4(String src, String dst, int protocol, byte[] l4) {
        ByteArrayOutputStream ip = new ByteArrayOutputStream();
        ip.write(0x45);
        ip.write(0);
        u16(ip, 20 + l4.length);
        u16(ip, 1);
        u16(ip, 0);
        ip.write(64);
        ip.write(protocol);
        u16(ip, 0);
        ip.writeBytes(ip(src));
        ip.writeBytes(ip(dst));
        ip.writeBytes(l4);
        return ip.toByteArray();
    }

    static byte[] ethernet(String src, String dst, int type, byte[] body) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.writeBytes(mac(dst));
        f.writeBytes(mac(src));
        u16(f, type);
        f.writeBytes(body);
        return f.toByteArray();
    }

    static byte[] ip(String address) {
        String[] parts = address.split("\\.");
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) {
            out[i] = (byte) Integer.parseInt(parts[i]);
        }
        return out;
    }

    static byte[] mac(String mac) {
        String[] parts = mac.split(":");
        byte[] out = new byte[6];
        for (int i = 0; i < 6; i++) {
            out[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return out;
    }

    private static void u16(ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void u32(ByteArrayOutputStream out, long v) {
        u16(out, (int) (v >> 16));
        u16(out, (int) v);
    }
}
