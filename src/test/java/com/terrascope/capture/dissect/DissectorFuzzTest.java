package com.terrascope.capture.dissect;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.HOST6_A;
import static com.terrascope.capture.TestPackets.HOST6_B;
import static com.terrascope.capture.TestPackets.HOST_A;
import static com.terrascope.capture.TestPackets.HOST_B;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.SYN;
import static com.terrascope.capture.TestPackets.ascii;
import static com.terrascope.capture.TestPackets.concat;
import static com.terrascope.capture.TestPackets.dnsAnswer;
import static com.terrascope.capture.TestPackets.dnsHeader;
import static com.terrascope.capture.TestPackets.dnsQuestion;
import static com.terrascope.capture.TestPackets.ethernet;
import static com.terrascope.capture.TestPackets.ethernet4;
import static com.terrascope.capture.TestPackets.ethernet6;
import static com.terrascope.capture.TestPackets.hex;
import static com.terrascope.capture.TestPackets.icmp;
import static com.terrascope.capture.TestPackets.ip4;
import static com.terrascope.capture.TestPackets.ipv4;
import static com.terrascope.capture.TestPackets.ipv6;
import static com.terrascope.capture.TestPackets.loopback;
import static com.terrascope.capture.TestPackets.mac;
import static com.terrascope.capture.TestPackets.tcp;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.tcpFromB;
import static com.terrascope.capture.TestPackets.u16;
import static com.terrascope.capture.TestPackets.u32;
import static com.terrascope.capture.TestPackets.u8;
import static com.terrascope.capture.TestPackets.udp;
import static com.terrascope.capture.TestPackets.udpFromA;
import static com.terrascope.capture.TestPackets.udpFromB;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Feeds every decoder random and mutated bytes: no exception, no hang, and the layers still tile
 * the packet with every field inside its layer ({@link Dissected} checks that for each case).
 * Seeded, so a failure repeats; the time spent is {@code terrascope.fuzz.millis} per decoder.
 */
class DissectorFuzzTest {

    private static final long MILLIS_PER_SEED = Long.getLong("terrascope.fuzz.millis", 180);
    private static final StreamView[] VIEWS = {
            StreamView.ALONE, new StreamView(0, true, 12345, 777, 7, 0xff), StreamView.numbered(4)};

    private record Seed(String name, int linkType, byte[] bytes) {
    }

    private static List<Seed> seeds() {
        byte[] name = ascii("example.com");
        byte[] sni = concat(u16(0), u16(name.length + 5), u16(name.length + 3), u8(0), u16(name.length), name);
        byte[] helloBody = concat(u16(0x0303), new byte[32], u8(0), u16(2), u16(0x1301), u8(1), u8(0),
                u16(sni.length), sni);
        byte[] tls = concat(u8(22), u16(0x0301), u16(helloBody.length + 4), u8(1), u8(0), u16(helloBody.length),
                helloBody);
        byte[] dhcp = concat(u8(1), u8(1), u8(6), u8(0), u32(1), new byte[20], mac("02:00:00:00:00:0A"),
                new byte[202], u32(0x63825363L), hex("350101", "0c0474657374", "ff"));
        byte[] dnsResponse = concat(dnsHeader(1, 0x8180, 1, 2, 0, 0), dnsQuestion("a.example.com", 1),
                dnsAnswer(1, 60, ip4("10.0.0.1")), dnsAnswer(28, 60, new byte[16]));
        List<Seed> seeds = new ArrayList<>();
        seeds.add(new Seed("arp", Dissector.LINK_ETHERNET, ethernet("FF:FF:FF:FF:FF:FF", "02:00:00:00:00:0A",
                0x0806, concat(u16(1), u16(0x0800), u8(6), u8(4), u16(1), new byte[20]))));
        seeds.add(new Seed("tcp-syn", Dissector.LINK_ETHERNET, ethernet4(ipv4(HOST_A, HOST_B, 6,
                tcp(1, 2, 3, 0, SYN, 100, hex("020405b401030308040208", "0a00000000000000000000"), new byte[0])))));
        seeds.add(new Seed("tls", Dissector.LINK_ETHERNET, tcpFromA(443, 1, 1, PSH | ACK, tls)));
        seeds.add(new Seed("http", Dissector.LINK_ETHERNET, tcpFromB(80, 1, 1, PSH | ACK,
                ascii("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nHost: x\r\n\r\nbody"))));
        seeds.add(new Seed("dns", Dissector.LINK_ETHERNET, udpFromB(53, 5000, dnsResponse)));
        seeds.add(new Seed("dns-tcp", Dissector.LINK_ETHERNET, tcpFromB(53, 1, 1, PSH | ACK,
                concat(u16(dnsResponse.length), dnsResponse))));
        seeds.add(new Seed("mdns", Dissector.LINK_ETHERNET, udpFromA(5353, 5353, dnsResponse)));
        seeds.add(new Seed("nbns", Dissector.LINK_ETHERNET, udpFromA(137, 137, dnsResponse)));
        seeds.add(new Seed("dhcp", Dissector.LINK_ETHERNET, udpFromA(68, 67, dhcp)));
        seeds.add(new Seed("ntp", Dissector.LINK_ETHERNET, udpFromA(123, 123, concat(u8(0x24), new byte[47]))));
        seeds.add(new Seed("ssdp", Dissector.LINK_ETHERNET, udpFromA(1900, 1900,
                ascii("NOTIFY * HTTP/1.1\r\nNT: upnp:rootdevice\r\n\r\n"))));
        seeds.add(new Seed("quic", Dissector.LINK_ETHERNET, udpFromA(5000, 443, concat(u8(0xc0), u32(1), u8(4),
                hex("01020304"), u8(4), hex("05060708"), hex("05"), hex("0102030405"), hex("4040"),
                new byte[64]))));
        seeds.add(new Seed("ssh", Dissector.LINK_ETHERNET, tcpFromB(22, 1, 1, PSH | ACK,
                ascii("SSH-2.0-OpenSSH_9.6\r\n"))));
        seeds.add(new Seed("icmp", Dissector.LINK_ETHERNET, ethernet4(ipv4(HOST_A, HOST_B, 1, icmp(3, 3,
                concat(new byte[4], ipv4(HOST_B, HOST_A, 6, tcp(1, 2, 3, 4, ACK, 5, new byte[0]))))))));
        seeds.add(new Seed("icmpv6", Dissector.LINK_ETHERNET, ethernet6(ipv6(HOST6_A, HOST6_B, 58, icmp(134, 0,
                concat(new byte[12], hex("0101020000000001", "0304400000000000000000000000000020010db8000000000000000000000000"))
        )))));
        seeds.add(new Seed("igmp", Dissector.LINK_ETHERNET, ethernet4(ipv4(HOST_A, "224.0.0.22", 2,
                concat(u8(0x22), u8(0), u16(0), u16(0), u16(2), hex("04000000e00000fb"),
                        hex("03000001e00000fc0a000001"))))));
        seeds.add(new Seed("ipv6-ext", Dissector.LINK_ETHERNET, ethernet6(ipv6(HOST6_A, HOST6_B, 0,
                concat(u8(44), u8(0), hex("050200000100"), u8(17), u8(0), hex("0000"), u32(9),
                        udp(1, 2, new byte[8]))))));
        seeds.add(new Seed("vlan-llc", Dissector.LINK_ETHERNET, ethernet("01:80:C2:00:00:00", "02:00:00:00:00:0A",
                0x8100, concat(u16(1), u16(38), hex("aaaa03000000"), u16(0x0800), new byte[30]))));
        seeds.add(new Seed("loopback", Dissector.LINK_LOOPBACK, loopback(2, ipv4("127.0.0.1", "127.0.0.1", 17,
                udp(53, 53, dnsResponse)))));
        seeds.add(new Seed("loopback6", Dissector.LINK_LOOPBACK, loopback(23, ipv6("::1", "::1", 6,
                tcp(1, 2, 3, 4, PSH | ACK, 5, tls)))));
        return seeds;
    }

    @Test
    void mutatedPacketsNeverBreakTheDissector() {
        for (Seed seed : seeds()) {
            Random random = new Random(seed.name().hashCode());
            assertTimeoutPreemptively(Duration.ofMillis(MILLIS_PER_SEED * 20 + 5_000),
                    () -> fuzz(seed, random), "decoder hung on seed " + seed.name());
        }
    }

    @Test
    void randomBytesNeverBreakTheDissector() {
        Random random = new Random(42);
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            long end = System.nanoTime() + MILLIS_PER_SEED * 2_000_000;
            while (System.nanoTime() < end) {
                byte[] bytes = new byte[random.nextInt(200)];
                random.nextBytes(bytes);
                check("random", bytes, random.nextBoolean() ? Dissector.LINK_ETHERNET : Dissector.LINK_LOOPBACK,
                        random);
            }
        });
    }

    private static void fuzz(Seed seed, Random random) {
        long end = System.nanoTime() + MILLIS_PER_SEED * 1_000_000;
        int rounds = 0;
        while (System.nanoTime() < end || rounds < 200) {
            check(seed.name(), mutate(seed.bytes(), random), seed.linkType(), random);
            rounds++;
        }
    }

    private static void check(String name, byte[] bytes, int linkType, Random random) {
        int originalLength = random.nextInt(4) == 0 ? bytes.length + random.nextInt(2000) : bytes.length;
        try {
            Frame frame = new Frame();
            Dissector.scanHeaders(frame, bytes, bytes.length, originalLength, linkType, new FieldValues());
            Dissector.scanPayload(frame, random.nextBoolean());
            for (StreamView view : VIEWS) {
                Dissector.info(frame, view);
                Dissector.layers(frame, view);
            }
            Dissected.of(bytes, linkType, VIEWS[random.nextInt(VIEWS.length)]);
        } catch (Throwable failure) {
            fail("seed " + name + " failed on " + hexOf(bytes), failure);
        }
    }

    private static byte[] mutate(byte[] original, Random random) {
        byte[] bytes = original.clone();
        int edits = 1 + random.nextInt(6);
        for (int i = 0; i < edits && bytes.length > 0; i++) {
            int position = random.nextInt(bytes.length);
            switch (random.nextInt(7)) {
                case 0 -> bytes[position] = (byte) random.nextInt(256);
                case 1 -> bytes[position] ^= (byte) (1 << random.nextInt(8));
                case 2 -> bytes[position] = 0;
                case 3 -> bytes[position] = (byte) 0xff;
                case 4 -> {
                    if (position + 1 < bytes.length) {
                        int value = random.nextBoolean() ? 0xffff : 0;
                        bytes[position] = (byte) (value >>> 8);
                        bytes[position + 1] = (byte) value;
                    }
                }
                case 5 -> bytes = Arrays.copyOf(bytes, random.nextInt(bytes.length + 1));
                default -> {
                    byte[] longer = new byte[bytes.length + 1 + random.nextInt(16)];
                    random.nextBytes(longer);
                    System.arraycopy(bytes, 0, longer, 0, position);
                    System.arraycopy(bytes, position, longer, longer.length - (bytes.length - position),
                            bytes.length - position);
                    bytes = longer;
                }
            }
        }
        return bytes;
    }

    private static String hexOf(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte value : bytes) {
            text.append(String.format("%02x", value));
        }
        return text.toString();
    }
}
