package com.terrascope.capture.store;

import com.terrascope.capture.TestStores;
import com.terrascope.capture.dissect.AddressKind;
import com.terrascope.capture.dissect.Dissector;
import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.dissect.FieldValues;
import com.terrascope.capture.dissect.Frame;
import com.terrascope.capture.dissect.LayerState;
import com.terrascope.capture.dissect.Protocol;
import com.terrascope.capture.dissect.StreamView;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.capture.filter.FilterSubject;
import com.terrascope.model.capture.ProtocolKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.BROADCAST;
import static com.terrascope.capture.TestPackets.HOST6_A;
import static com.terrascope.capture.TestPackets.HOST6_B;
import static com.terrascope.capture.TestPackets.HOST_A;
import static com.terrascope.capture.TestPackets.HOST_B;
import static com.terrascope.capture.TestPackets.MAC_A;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.RST;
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
import static com.terrascope.capture.TestPackets.mac;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.tcpFromB;
import static com.terrascope.capture.TestPackets.u16;
import static com.terrascope.capture.TestPackets.u8;
import static com.terrascope.capture.TestPackets.udp;
import static com.terrascope.capture.TestPackets.udpFromA;
import static com.terrascope.capture.TestPackets.udpFromB;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The display filter must give the same answer from the in-memory columns as from decoding the
 * whole packet. Thousands of mutated packets, more than one column chunk, against filters on every
 * field.
 */
class FilterEquivalenceTest {

    @TempDir
    Path folder;

    private static final List<String> FILTERS = List.of(
            "frame.len > 60", "frame.cap_len < 80", "frame.number >= 100", "eth.addr == " + MAC_A,
            "eth.dst == " + BROADCAST, "eth.type == 0x0806", "arp.opcode == 1", "ip.addr == " + HOST_A,
            "ip.src == 192.168.0.0/16", "ip.dst != " + HOST_B, "ip.ttl < 64", "ip.proto == 17",
            "ipv6.addr == " + HOST6_A, "ipv6.dst == 2001:db8::/32", "icmp.type == 8", "icmp.code != 0",
            "icmpv6.type == 128", "tcp.port == 443", "tcp.srcport == 51000", "tcp.dstport > 1000",
            "tcp.flags.syn == 1", "tcp.flags.ack == 0", "tcp.flags.fin == 1", "tcp.flags.reset == 1",
            "tcp.flags.push == 0", "tcp.len > 0", "tcp.stream == 0", "udp.port == 53", "udp.srcport != 53",
            "udp.stream == 1", "dns.qry.name contains \"example\"", "dns.flags.rcode == 0", "dns.flags.response == 1",
            "http.host == \"example.com\"", "http.request.method == \"GET\"", "http.request.uri contains \"/\"",
            "http.response.code >= 400", "tls.handshake.type == 1", "tls.handshake.extensions_server_name contains ex",
            "problem", "tcp", "udp", "dns", "http", "tls", "arp", "icmp", "icmpv6", "ip", "ipv6", "data", "quic",
            "eth.src", "tcp.port", "!ip.addr", "tcp.port != 443 && !udp");

    static List<byte[]> samples() {
        byte[] name = ascii("example.com");
        byte[] sni = concat(u16(0), u16(name.length + 5), u16(name.length + 3), u8(0), u16(name.length), name);
        byte[] body = concat(u16(0x0303), new byte[32], u8(0), u16(2), u16(0x1301), u8(1), u8(0), u16(sni.length),
                sni);
        byte[] tls = concat(u8(22), u16(0x0301), u16(body.length + 4), u8(1), u8(0), u16(body.length), body);
        return List.of(
                ethernet(BROADCAST, MAC_A, 0x0806, concat(u16(1), u16(0x0800), u8(6), u8(4), u16(1), mac(MAC_A),
                        ip4(HOST_A), new byte[6], ip4("192.168.1.1"))),
                tcpFromA(443, 1, 1, PSH | ACK, tls),
                tcpFromB(443, 1, 1, RST | ACK, new byte[0]),
                tcpFromA(80, 1, 1, PSH | ACK, ascii("GET /x HTTP/1.1\r\nHost: example.com\r\n\r\n")),
                tcpFromB(80, 1, 1, PSH | ACK, ascii("HTTP/1.1 404 Not Found\r\n\r\n")),
                udpFromA(50000, 53, concat(dnsHeader(9, 0x0100, 1, 0, 0, 0), dnsQuestion("www.example.com", 1))),
                udpFromB(53, 50000, concat(dnsHeader(9, 0x8183, 1, 1, 0, 0), dnsQuestion("www.example.com", 1),
                        dnsAnswer(1, 5, ip4("10.0.0.1")))),
                ethernet4(ipv4(HOST_A, HOST_B, 1, icmp(8, 0, hex("00010001")))),
                ethernet6(ipv6(HOST6_A, HOST6_B, 58, icmp(128, 0, hex("00010001")))),
                ethernet6(ipv6(HOST6_A, HOST6_B, 17, udp(5353, 5353, concat(dnsHeader(0, 0, 1, 0, 0, 0),
                        dnsQuestion("printer.local", 12))))));
    }

    @Test
    void columnsAndDecodingAgreeOnEveryFilter() throws Exception {
        Random random = new Random(7);
        List<byte[]> base = samples();
        List<byte[]> packets = new ArrayList<>();
        for (int i = 0; i < Packets.CHUNK + 4_000; i++) {
            byte[] bytes = base.get(random.nextInt(base.size())).clone();
            if (random.nextInt(3) == 0) {
                for (int edit = 0; edit < 3; edit++) {
                    bytes[random.nextInt(bytes.length)] = (byte) random.nextInt(256);
                }
            }
            if (random.nextInt(10) == 0) {
                bytes = java.util.Arrays.copyOf(bytes, random.nextInt(bytes.length + 1));
            }
            packets.add(bytes);
        }
        try (Packets store = TestStores.ethernet(folder, packets)) {
            List<DisplayFilter> filters = new ArrayList<>();
            for (String text : FILTERS) {
                filters.add(DisplayFilter.compile(text));
            }
            PacketFields columns = store.fields();
            for (int index = 0; index < store.size(); index++) {
                FilterSubject decoded = decoded(store, index);
                columns.at(index);
                for (DisplayFilter filter : filters) {
                    assertEquals(filter.matches(decoded), filter.matches(columns),
                            "packet " + (index + 1) + ", filter " + filter);
                }
            }
        }
    }

    /** The packet decoded from scratch, with every value taken from the decode, not the columns. */
    private static FilterSubject decoded(Packets store, int index) {
        byte[] bytes = store.bytes(index);
        Frame frame = new Frame();
        FieldValues values = new FieldValues();
        Dissector.scanHeaders(frame, bytes, bytes.length, store.originalLength(index), Dissector.LINK_ETHERNET,
                values);
        Dissector.scanPayload(frame, store.kind(index) == ProtocolKind.QUIC);
        values.number(FieldKey.FRAME_NUMBER, index + 1L);
        values.number(FieldKey.FRAME_LEN, frame.originalLength());
        values.number(FieldKey.FRAME_CAP_LEN, frame.capturedLength());
        if (frame.addressKind() == AddressKind.IPV4) {
            values.address(FieldKey.IP_SRC, 0, frame.sourceLow());
            values.address(FieldKey.IP_DST, 0, frame.destinationLow());
        } else if (frame.addressKind() == AddressKind.IPV6) {
            values.address(FieldKey.IPV6_SRC, frame.sourceHigh(), frame.sourceLow());
            values.address(FieldKey.IPV6_DST, frame.destinationHigh(), frame.destinationLow());
        }
        if (frame.sourcePort() >= 0 && (frame.tcp() || frame.udp())) {
            values.number(frame.tcp() ? FieldKey.TCP_SRCPORT : FieldKey.UDP_SRCPORT, frame.sourcePort());
            values.number(frame.tcp() ? FieldKey.TCP_DSTPORT : FieldKey.UDP_DSTPORT, frame.destinationPort());
        }
        int tcp = frame.layerOf(Protocol.TCP);
        if (tcp >= 0 && frame.layerLength(tcp) >= 14) {
            values.flag(FieldKey.TCP_FLAGS_SYN, (frame.tcpFlags() & Frame.TCP_SYN) != 0);
            values.flag(FieldKey.TCP_FLAGS_ACK, (frame.tcpFlags() & Frame.TCP_ACK) != 0);
            values.flag(FieldKey.TCP_FLAGS_FIN, (frame.tcpFlags() & Frame.TCP_FIN) != 0);
            values.flag(FieldKey.TCP_FLAGS_RESET, (frame.tcpFlags() & Frame.TCP_RST) != 0);
            values.flag(FieldKey.TCP_FLAGS_PUSH, (frame.tcpFlags() & Frame.TCP_PSH) != 0);
        }
        if (tcp >= 0 && frame.layerState(tcp) == LayerState.COMPLETE) {
            values.number(FieldKey.TCP_LEN, frame.payloadLength());
        }
        StreamView stream = store.streamView(index);
        if (stream.stream() >= 0) {
            values.number(frame.tcp() ? FieldKey.TCP_STREAM : FieldKey.UDP_STREAM, stream.stream());
        }
        int mask = frame.layerMask();
        int notes = store.notes(index);
        return new FilterSubject() {
            @Override
            public int layerMask() {
                return mask;
            }

            @Override
            public int notes() {
                return notes;
            }

            @Override
            public FieldValues values(FieldKey key) {
                return values;
            }
        };
    }
}
