package com.terrascope.capture.filter;

import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.FilterProblem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DisplayFilterSyntaxTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "", "   ", "tcp", "dns", "TCP", "problem", "!problem", "not arp",
            "tcp.port == 443", "tcp.port eq 443", "tcp.port != 80", "frame.len > 1000", "frame.len <= 60",
            "frame.number >= 0x10", "ip.addr == 192.168.1.42", "ip.addr == 192.168.1.0/24", "ip.src == 0.0.0.0/0",
            "ipv6.addr == fe80::1", "ipv6.dst == ff02::/16", "ipv6.addr == ::ffff:10.0.0.1",
            "eth.addr == 00:1A:2B:3C:4D:5E", "eth.src == 00-1a-2b-3c-4d-5e",
            "tcp.flags.syn == 1 && tcp.flags.ack == 0", "tcp.flags.reset == true",
            "dns.qry.name contains \"example\"", "http.host == \"example.com\"", "http.request.method == GET",
            "http.response.code >= 400", "tls.handshake.extensions_server_name contains example",
            "dns.flags.rcode != 0", "tcp.len > 0", "udp.port == 53 || udp.port == 5353",
            "(tcp || udp) && !(dns)", "((((tcp))))", "tcp.port", "!tcp.port", "ip && tcp and not udp or arp",
            "http.host == \"a \\\"quoted\\\" \\\\ name\"", "dns.qry.name == \"bücher.de\""})
    void accepts(String text) {
        assertEquals(Optional.empty(), DisplayFilter.check(text), text);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '#', quoteCharacter = '`', value = {
            "tcp.port = 443 # 9 # Use == to compare",
            "tcp & udp # 4 # Use && to combine conditions",
            "tcp | udp # 4 # Use || to combine conditions",
            "foo.bar == 1 # 0 # Unknown field or protocol \"foo.bar\"",
            "tcp.port == abc # 12 # tcp.port needs a number",
            "tcp.port == # 11 # A value is missing after ==",
            "tcp.port contains 4 # 9 # tcp.port can only be compared with ==, !=, <, <=, > or >=",
            "ip.addr > 10.0.0.1 # 8 # ip.addr can only be compared with == or !=",
            "ip.addr == 10.0.0.1/33 # 20 # The network size after / must be 0 to 32",
            "ip.addr == fe80::1 # 11 # ip.addr is for IPv4; use ipv6.addr for IPv6 addresses",
            "ipv6.addr == 10.0.0.1 # 13 # ipv6.addr is for IPv6; use ip.addr for IPv4 addresses",
            "eth.addr == 10.0.0.1 # 12 # eth.addr needs a MAC address",
            "tcp.flags.syn == 2 # 17 # tcp.flags.syn needs 1 or 0",
            "(tcp # 0 # A closing parenthesis is missing for this (",
            "tcp) # 3 # This ) has no matching (",
            "tcp udp # 4 # Expected && or || before \"udp\"",
            "tcp && # 6 # Expected a field or protocol at the end",
            "() # 1 # Expected a field or protocol, not )",
            "http.host == \"abc # 13 # The quoted text is not closed with \"",
            "tcp == 1 # 4 # \"tcp\" cannot be compared",
            "192.168.1.1 # 0 # A value needs a field in front of it",
            "tcp.port == 99999999999999999 # 12 # tcp.port needs a number",
            "tcp && é # 7 # The character 'é' cannot be used here",
    })
    void rejectsWithPosition(String text, int position, String message) {
        FilterProblem problem = DisplayFilter.check(text).orElseThrow(() -> new AssertionError("accepted: " + text));
        assertEquals(position, problem.position(), text + " → " + problem.message());
        assertTrue(problem.message().startsWith(message), problem.message());
    }

    @Test
    void deepNestingIsAProblemNotAStackOverflow() {
        String nested = "(".repeat(100_000) + "tcp" + ")".repeat(100_000);
        FilterProblem problem = DisplayFilter.check(nested).orElseThrow();
        assertEquals("The filter is nested too deeply", problem.message());
        assertEquals(Parser.DEEPEST, problem.position());
        assertTrue(DisplayFilter.check("!".repeat(100_000) + "tcp").isPresent());
        assertEquals(Optional.empty(), DisplayFilter.check("(".repeat(60) + "tcp" + ")".repeat(60)));
    }

    @Test
    void tenThousandTermsCompileQuickly() {
        String many = String.join(" || ", java.util.Collections.nCopies(10_000, "tcp.port == 443"));
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertFalse(DisplayFilter.compile(many).matchesAll()));
    }

    @Test
    void controlCharactersAndUnterminatedEscapesAreProblems() {
        assertEquals(4, DisplayFilter.check("tcp \u0000").orElseThrow().position());
        assertTrue(DisplayFilter.check("tcp \u0000").orElseThrow().message().contains("U+0000"));
        assertTrue(DisplayFilter.check("http.host == \"a\\").isPresent());
        assertTrue(DisplayFilter.check("http.host == \"a\\n\"").isPresent());
    }

    @Test
    void blankIsAll() throws FilterSyntaxException {
        assertTrue(DisplayFilter.compile(null).matchesAll());
        assertTrue(DisplayFilter.compile("  ").matchesAll());
        assertEquals("tcp", DisplayFilter.compile("  tcp ").text());
    }

    @Test
    void decodingIsOnlyNeededForDecodedFields() throws FilterSyntaxException {
        assertFalse(DisplayFilter.compile("ip.addr == 10.0.0.1 && tcp.port == 443 && problem").decodes());
        assertTrue(DisplayFilter.compile("tcp || dns.qry.name contains x").decodes());
    }

    @Test
    void everyFieldKeyFitsTheKeySets() {
        assertTrue(FieldKey.values().length <= Long.SIZE);
    }

    @Test
    void fieldListNamesTheRequiredFieldsAndEveryExampleCompiles() {
        Set<String> names = Vocabulary.fields().stream().map(FilterField::name).collect(Collectors.toSet());
        for (String required : List.of("frame.len", "frame.number", "eth.addr", "eth.src", "eth.dst", "ip.addr",
                "ip.src", "ip.dst", "ipv6.addr", "ipv6.src", "ipv6.dst", "tcp.port", "tcp.srcport", "tcp.dstport",
                "tcp.flags.syn", "tcp.flags.ack", "tcp.flags.fin", "tcp.flags.reset", "tcp.len", "udp.port",
                "udp.srcport", "udp.dstport", "dns.qry.name", "dns.flags.rcode", "http.host", "http.request.method",
                "http.response.code", "tls.handshake.extensions_server_name", "problem", "eth", "arp", "ip", "ipv6",
                "icmp", "icmpv6", "igmp", "tcp", "udp", "dns", "mdns", "llmnr", "nbns", "dhcp", "ntp", "ssdp", "http",
                "tls", "quic", "ssh")) {
            assertTrue(names.contains(required), required);
        }
        for (FilterField field : Vocabulary.fields()) {
            assertEquals(Optional.empty(), DisplayFilter.check(field.example()), field.example());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "192.168.1.42            | ip.addr == 192.168.1.42",
            "FE80::0001              | ipv6.addr == fe80::1",
            "fe80::1%12              | ipv6.addr == fe80::1",
            "[2001:db8::2]           | ipv6.addr == 2001:db8::2",
            "00-1a-2b-3c-4d-5e       | eth.addr == 00:1A:2B:3C:4D:5E",
    })
    void hostFilterIsAcceptedByTheGrammar(String address, String expected) {
        String filter = Vocabulary.hostFilter(address);
        assertEquals(expected, filter);
        assertEquals(Optional.empty(), DisplayFilter.check(filter));
    }

    @Test
    void hostFilterRejectsNames() {
        assertThrows(IllegalArgumentException.class, () -> Vocabulary.hostFilter("example.com"));
        assertThrows(IllegalArgumentException.class, () -> Vocabulary.hostFilter(null));
    }
}
