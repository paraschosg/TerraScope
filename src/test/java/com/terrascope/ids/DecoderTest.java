package com.terrascope.ids;

import com.terrascope.ids.packet.Decoder;
import com.terrascope.ids.packet.Packet;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecoderTest {

    private static Packet decode(byte[] frame) {
        return Decoder.decode(frame, 1_000_000_000L, Decoder.Link.AUTO);
    }

    @Test
    void httpRequestHeadIsDecoded() {
        Packet p = decode(Frames.tcp("192.168.1.42", 51000, "93.184.216.34", 80, 0x18,
                "GET /index.html?q=1 HTTP/1.1\r\nHost: Example.COM\r\nUser-Agent: curl/8.4\r\nAccept: */*\r\n\r\n"));
        assertEquals("192.168.1.42", p.source);
        assertEquals("93.184.216.34", p.destination);
        assertEquals(51000, p.sourcePort);
        assertEquals(80, p.destinationPort);
        assertTrue(p.tcp());
        assertTrue(p.flag(Packet.PSH) && p.flag(Packet.ACK));
        assertEquals("GET", p.httpMethod);
        assertEquals("/index.html?q=1", p.httpUri);
        assertEquals("example.com", p.httpHost);
        assertEquals("curl/8.4", p.httpUserAgent);
        assertTrue(new String(p.httpHeaders, StandardCharsets.ISO_8859_1).startsWith("Host: Example.COM\r\n"));
        assertEquals("HTTP", p.protocolName());
        assertEquals(64, p.ttl);
    }

    @Test
    void dnsQuestionAndAnswer() {
        Packet q = decode(Frames.dns("192.168.1.42", 53000, "192.168.1.1", 53, 0x1234, "www.Example.com", false, null));
        assertTrue(q.dns);
        assertFalse(q.dnsResponse);
        assertEquals(0x1234, q.dnsId);
        assertEquals("www.example.com", q.dnsQuery);
        Packet a = decode(Frames.dns("192.168.1.1", 53, "192.168.1.42", 53000, 0x1234, "www.example.com", true, "93.184.216.34"));
        assertTrue(a.dnsResponse);
        assertEquals(List.of("93.184.216.34"), a.dnsAnswers);
        assertEquals("DNS", a.protocolName());
    }

    @Test
    void arpDhcpTlsIcmp() {
        Packet arp = decode(Frames.arpReply(Frames.MAC_B, "192.168.1.1", Frames.MAC_A, "192.168.1.42"));
        assertEquals(2, arp.arpOperation);
        assertEquals(Frames.MAC_B, arp.arpSenderMac);
        assertEquals("192.168.1.1", arp.arpSenderIp);
        assertEquals("ARP", arp.protocolName());

        Packet dhcp = decode(Frames.dhcpOffer("192.168.1.1", "192.168.1.50", "AA:BB:CC:DD:EE:FF"));
        assertEquals(2, dhcp.dhcpType);
        assertEquals("192.168.1.1", dhcp.dhcpServerId);
        assertEquals("192.168.1.50", dhcp.dhcpOffered);
        assertEquals("AA:BB:CC:DD:EE:FF", dhcp.dhcpClientMac);

        Packet tls = decode(Frames.clientHello("192.168.1.42", "142.250.180.4", "Mail.Google.com", 0x0303));
        assertTrue(tls.tlsClientHello);
        assertEquals("mail.google.com", tls.tlsSni);
        assertEquals(0x0303, tls.tlsClientVersion);

        Packet ping = decode(Frames.icmp("192.168.1.42", "8.8.8.8", 8, 0));
        assertEquals(8, ping.icmpType);
        assertEquals(0, ping.icmpCode);
        assertEquals("ping", new String(ping.payload(), StandardCharsets.ISO_8859_1));
    }

    @Test
    void loopbackFramingIsRecognised() {
        byte[] ip = Frames.ipv4("127.0.0.1", "127.0.0.1", 17, new byte[]{0, 53, 0, 53, 0, 8, 0, 0});
        byte[] loopback = new byte[ip.length + 4];
        loopback[0] = 2;
        System.arraycopy(ip, 0, loopback, 4, ip.length);
        Packet p = decode(loopback);
        assertEquals("127.0.0.1", p.source);
        assertEquals(53, p.destinationPort);
        assertNull(p.sourceMac);
    }

    @Test
    void neverThrowsOnGarbage() {
        Random random = new Random(42);
        byte[] good = Frames.tcp("10.0.0.1", 1, "10.0.0.2", 80, 0x18, "GET / HTTP/1.1\r\nHost: x\r\n\r\n");
        for (int i = 0; i < 20_000; i++) {
            byte[] frame = random.nextBoolean() ? new byte[random.nextInt(200)] : good.clone();
            for (int j = 0; j < frame.length; j++) {
                if (random.nextInt(8) == 0) {
                    frame[j] = (byte) random.nextInt(256);
                }
            }
            byte[] cut = java.util.Arrays.copyOf(frame, random.nextInt(frame.length + 1));
            decode(cut);
        }
    }
}
