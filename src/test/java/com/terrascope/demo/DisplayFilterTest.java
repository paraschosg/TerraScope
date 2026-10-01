package com.terrascope.demo;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DisplayFilterTest {

    private static SamplePacketStore store;

    @BeforeAll
    static void load() {
        store = new SamplePacketStore(SampleTime.manual(SampleTime.REFERENCE));
        store.append(SampleCaptures.samplePackets(0));
    }

    private static int count(String expression) throws DisplayFilter.FilterException {
        DisplayFilter filter = DisplayFilter.parse(expression);
        int matches = 0;
        for (int index = 0; index < store.size(); index++) {
            if (filter.matches(store.packet(index))) {
                matches++;
            }
        }
        return matches;
    }

    private static int count(Predicate<SamplePacketStore.Packet> test) {
        int matches = 0;
        for (int index = 0; index < store.size(); index++) {
            if (test.test(store.packet(index))) {
                matches++;
            }
        }
        return matches;
    }

    @Test
    void protocolsAndFieldsSelectWhatTheySay() throws Exception {
        assertEquals(store.size(), count(""));
        assertEquals(count(p -> p.facts().tcp), count("tcp"));
        assertEquals(count(p -> p.facts().tcp && (p.facts().sourcePort == 443 || p.facts().destinationPort == 443)),
                count("tcp.port == 443"));
        assertEquals(count(p -> p.facts().tcp && p.facts().sourcePort == 443), count("tcp.srcport == 443"));
        assertEquals(count(p -> SampleNetwork.NAS.equals(p.facts().networkSource)
                || SampleNetwork.NAS.equals(p.facts().networkDestination)), count("ip.addr == 192.168.1.10"));
        assertEquals(count("ip.src == 192.168.1.42") + count("ip.dst == 192.168.1.42")
                - count("ip.src == 192.168.1.42 && ip.dst == 192.168.1.42"), count("ip.addr == 192.168.1.42"));
        assertEquals(store.size() - count("dns"), count("!dns"));
        assertEquals(count("not dns"), count("!dns"));
        assertEquals(count("tcp || udp"), count("tcp") + count("udp") - count("tcp && udp"));
        assertEquals(count(p -> p.facts().udp && p.facts().sourcePort >= 0
                && (p.facts().sourcePort == 53 || p.facts().destinationPort == 53)), count("udp.port == 53"));
        assertEquals(count(p -> p.facts().originalLength > 1000), count("frame.len > 1000"));
        assertEquals(count("tcp.flags.syn == 1"), count("tcp.flags.syn"));
        assertEquals(count("tcp.flags.reset == 1"), count(p -> p.facts().flag(Frames.RST)));
        assertTrue(count("problem") > 0);
        assertTrue(count("dns.qry.name contains \"github\"") > 0);
        assertTrue(count("tls.handshake.extensions_server_name contains \"google\"") > 0);
        assertTrue(count("http.host == \"192.168.1.31\"") > 0);
        assertTrue(count("http.response.code >= 400") > 0);
        assertTrue(count("dns.flags.rcode == 3") > 0, "an NXDOMAIN answer");
        assertTrue(count("eth.addr == ff:ff:ff:ff:ff:ff") > 0);
        assertTrue(count("ip.dst == 224.0.0.0/4") > 0);
        assertEquals(count("frame.number <= 100"), 100);
        assertEquals(count("ip.addr != 192.168.1.10"), store.size() - count("ip.addr == 192.168.1.10"));
        assertTrue(count("(arp or icmp) and not ipv6") > 0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "foo                     | 0",
            "tcp.port = 80           | 9",
            "tcp.port ==             | 9",
            "tcp.port == abc         | 12",
            "(tcp                    | 0",
            "tcp)                    | 3",
            "tcp ==  1               | 4",
            "ip.addr == 999.1.1.1    | 11",
            "tcp &&                  | 6",
            "dns.qry.name == \"x     | 16",
            "tcp udp                 | 4",
            "frame.len > \"big\"     | 12",
    })
    void problemsPointAtTheirPosition(String expression, int position) {
        DisplayFilter.FilterException problem = assertThrows(DisplayFilter.FilterException.class,
                () -> DisplayFilter.parse(expression));
        assertEquals(position, problem.position, problem.getMessage());
    }
}
