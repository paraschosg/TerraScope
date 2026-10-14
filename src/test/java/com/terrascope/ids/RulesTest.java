package com.terrascope.ids;

import com.terrascope.ids.packet.Decoder;
import com.terrascope.ids.packet.Packet;
import com.terrascope.ids.rules.AddressSet;
import com.terrascope.ids.rules.FlowTable;
import com.terrascope.ids.rules.Inspection;
import com.terrascope.ids.rules.PortSet;
import com.terrascope.ids.rules.Rule;
import com.terrascope.ids.rules.RuleIndex;
import com.terrascope.ids.rules.RuleMatcher;
import com.terrascope.ids.rules.RuleParser;
import com.terrascope.ids.rules.Thresholds;
import com.terrascope.ids.rules.Variables;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RulesTest {

    private static final Map<String, String> VARS = Variables.defaults(List.of("192.168.1.0/24"));

    private static Rule rule(String text) {
        RuleParser.Result r = RuleParser.parse(text, VARS, "test");
        return assertInstanceOf(RuleParser.Result.Parsed.class, r, () -> r.toString()).rule();
    }

    private static String skipped(String text) {
        return assertInstanceOf(RuleParser.Result.Skipped.class, RuleParser.parse(text, VARS, "test")).reason();
    }

    private static boolean matches(Rule rule, byte[] frame) {
        return matches(rule, frame, new FlowTable());
    }

    private static boolean matches(Rule rule, byte[] frame, FlowTable flows) {
        Packet p = Decoder.decode(frame, 1_000_000_000L, Decoder.Link.AUTO);
        return RuleMatcher.matches(rule, new Inspection(p, flows.track(p)));
    }

    private static byte[] http(String payload) {
        return Frames.tcp("192.168.1.42", 51000, "93.184.216.34", 80, 0x18, payload);
    }

    @Test
    void headerAndMetadata() {
        Rule r = rule("alert tcp $HOME_NET any -> $EXTERNAL_NET [80,8080:8090] (msg:\"Test \\\"quoted\\\"\\; ok\"; "
                + "content:\"abc\"; classtype:trojan-activity; sid:100; rev:3;)");
        assertEquals(100, r.sid());
        assertEquals(3, r.rev());
        assertEquals("Test \"quoted\"; ok", r.msg());
        assertEquals(1, r.priority(), "from the class");
        assertEquals("A network Trojan was detected", r.category());
        assertTrue(r.source().matches("192.168.1.42"));
        assertTrue(r.source().matches("10.1.2.3"), "private ranges are home too");
        assertFalse(r.destination().matches("192.168.1.42"));
        assertTrue(r.destination().matches("93.184.216.34"));
        assertTrue(r.destinationPorts().matches(8085));
        assertFalse(r.destinationPorts().matches(443));
        assertEquals(2, rule("alert ip any any -> any any (msg:\"x\"; priority:2; classtype:trojan-activity; sid:1;)").priority());
    }

    @Test
    void addressesAndPorts() {
        AddressSet a = AddressSet.parse("[10.0.0.0/8,!10.1.0.0/16, 2001:db8::/32]", Map.of());
        assertTrue(a.matches("10.2.3.4"));
        assertFalse(a.matches("10.1.3.4"));
        assertTrue(a.matches("2001:db8::1"));
        assertFalse(a.matches("192.168.1.1"));
        assertFalse(a.matches((String) null));
        PortSet p = PortSet.parse("[1024:,!8080]", Map.of());
        assertTrue(p.matches(5000));
        assertFalse(p.matches(8080));
        assertFalse(p.matches(80));
        assertTrue(PortSet.parse("!80", Map.of()).matches(443));
    }

    @Test
    void unsupportedRulesAreSkippedWithAReason() {
        assertEquals("uses byte_test, which TerraScope does not support",
                skipped("alert tcp any any -> any any (msg:\"x\"; content:\"a\"; byte_test:4,>,1,0; sid:1;)"));
        assertEquals("needs Suricata's smb parser", skipped("alert smb any any -> any any (msg:\"x\"; sid:2;)"));
        assertEquals("unknown address variable $NOPE", skipped("alert tcp $NOPE any -> any any (msg:\"x\"; sid:3;)"));
        assertEquals("has no sid", skipped("alert tcp any any -> any any (msg:\"x\";)"));
        assertTrue(skipped("alert tcp any any -> any any (msg:\"x\"; pcre:\"/a/B\"; sid:4;)").contains("pcre flag B"));
        assertInstanceOf(RuleParser.Result.Blank.class, RuleParser.parse("# alert tcp any any -> any any (sid:5;)", VARS, "t"));
        assertInstanceOf(RuleParser.Result.Blank.class, RuleParser.parse("   ", VARS, "t"));
    }

    @Test
    void contentPositionsFollowSuricata() {
        byte[] f = http("GET /admin/login.php HTTP/1.1\r\nHost: x\r\n\r\n");
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"GET\"; depth:3; sid:1;)"), f));
        assertFalse(matches(rule("alert tcp any any -> any any (content:\"admin\"; depth:5; sid:1;)"), f));
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"admin\"; offset:5; depth:5; sid:1;)"), f));
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"/admin\"; content:\"login\"; distance:1; within:5; sid:1;)"), f));
        assertFalse(matches(rule("alert tcp any any -> any any (content:\"/admin\"; content:\"login\"; distance:2; within:5; sid:1;)"), f));
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"LOGIN.PHP\"; nocase; sid:1;)"), f));
        assertFalse(matches(rule("alert tcp any any -> any any (content:\"LOGIN.PHP\"; sid:1;)"), f));
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"|47 45 54 20|\"; startswith; sid:1;)"), f));
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"GET\"; content:!\"POST\"; sid:1;)"), f));
        assertFalse(matches(rule("alert tcp any any -> any any (content:\"GET\"; content:!\"admin\"; sid:1;)"), f));
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"GET\"; pcre:\"/\\/admin\\/[a-z]+\\.php/R\"; sid:1;)"), f));
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"GET\"; isdataat:20,relative; sid:1;)"), f));
        assertFalse(matches(rule("alert tcp any any -> any any (content:\"GET\"; isdataat:!20,relative; sid:1;)"), f));
    }

    @Test
    void backtrackingFindsALaterFirstMatch() {
        // The first "a" is too far from "b"; a later "a" works.
        byte[] f = http("a.................a.b");
        assertTrue(matches(rule("alert tcp any any -> any any (content:\"a\"; content:\"b\"; distance:0; within:3; sid:1;)"), f));
    }

    @Test
    void httpDnsAndTlsBuffers() {
        byte[] f = http("POST /upload HTTP/1.1\r\nHost: evil.example\r\nUser-Agent: WindowsPowerShell/5.1\r\nCookie: s=1\r\n\r\n");
        assertTrue(matches(rule("alert http any any -> any any (http.method; content:\"POST\"; http.uri; content:\"/upload\"; sid:1;)"), f));
        assertTrue(matches(rule("alert http any any -> any any (content:\"evil.example\"; http_host; sid:1;)"), f));
        assertFalse(matches(rule("alert http any any -> any any (http.uri; content:\"evil\"; sid:1;)"), f), "the host is not in the URI");
        assertTrue(matches(rule("alert http any any -> any any (http.user_agent; content:\"powershell\"; nocase; sid:1;)"), f));
        assertTrue(matches(rule("alert http any any -> any any (http.cookie; content:\"s=1\"; sid:1;)"), f));
        assertTrue(matches(rule("alert http any any -> any any (urilen:7; sid:1;)"), f));
        assertFalse(matches(rule("alert http any any -> any any (urilen:>10; sid:1;)"), f));

        byte[] q = Frames.dns("192.168.1.42", 53000, "192.168.1.1", 53, 1, "abc.duckdns.org", false, null);
        assertTrue(matches(rule("alert dns any any -> any any (dns.query; content:\"duckdns.org\"; endswith; sid:1;)"), q));
        assertFalse(matches(rule("alert tcp any any -> any any (sid:1;)"), q));

        byte[] t = Frames.clientHello("192.168.1.42", "1.2.3.4", "bad.example", 0x0303);
        assertTrue(matches(rule("alert tls any any -> any any (tls.sni; content:\"bad.example\"; sid:1;)"), t));
    }

    @Test
    void flowFlagsSizesAndIcmp() {
        FlowTable flows = new FlowTable();
        Rule toServer = rule("alert tcp any any -> any 21 (flow:to_server,established; content:\"PASS \"; sid:1;)");
        byte[] syn = Frames.tcp("192.168.1.42", 51000, "10.0.0.5", 21, 0x02, "");
        byte[] synAck = Frames.tcp("10.0.0.5", 21, "192.168.1.42", 51000, 0x12, "");
        byte[] ack = Frames.tcp("192.168.1.42", 51000, "10.0.0.5", 21, 0x10, "");
        byte[] pass = Frames.tcp("192.168.1.42", 51000, "10.0.0.5", 21, 0x18, "PASS hunter2\r\n");
        matches(toServer, syn, flows);
        matches(toServer, synAck, flows);
        matches(toServer, ack, flows);
        assertTrue(matches(toServer, pass, flows));
        Rule toClient = rule("alert tcp any any -> any any (flow:to_client; content:\"PASS\"; sid:2;)");
        assertFalse(matches(toClient, pass, flows));

        assertTrue(matches(rule("alert tcp any any -> any any (flags:S; sid:1;)"), syn));
        assertFalse(matches(rule("alert tcp any any -> any any (flags:S; sid:1;)"), synAck), "exactly SYN");
        assertTrue(matches(rule("alert tcp any any -> any any (flags:S+; sid:1;)"), synAck));
        assertTrue(matches(rule("alert tcp any any -> any any (flags:!R; sid:1;)"), synAck));
        assertTrue(matches(rule("alert tcp any any -> any any (dsize:>10; sid:1;)"), pass));
        assertFalse(matches(rule("alert tcp any any -> any any (dsize:<10; sid:1;)"), pass));
        assertTrue(matches(rule("alert icmp any any -> any any (itype:8; icode:0; sid:1;)"), Frames.icmp("1.1.1.1", "2.2.2.2", 8, 0)));
        assertFalse(matches(rule("alert icmp any any -> any any (itype:0; sid:1;)"), Frames.icmp("1.1.1.1", "2.2.2.2", 8, 0)));
        assertTrue(matches(rule("alert ip any any -> any any (ttl:64; ip_proto:tcp; sid:1;)"), pass));
        assertTrue(matches(rule("alert tcp 10.0.0.5 21 <> 192.168.1.42 any (sid:1;)"), pass), "either direction");
    }

    @Test
    void flowbitsChainRules() {
        FlowTable flows = new FlowTable();
        Rule set = rule("alert tcp any any -> any any (content:\"USER \"; flowbits:set,ftp.user; flowbits:noalert; sid:1;)");
        Rule check = rule("alert tcp any any -> any any (content:\"PASS \"; flowbits:isset,ftp.user; sid:2;)");
        byte[] user = Frames.tcp("192.168.1.42", 51000, "10.0.0.5", 21, 0x18, "USER bob\r\n");
        byte[] pass = Frames.tcp("192.168.1.42", 51000, "10.0.0.5", 21, 0x18, "PASS x\r\n");
        assertFalse(matches(check, pass, flows), "no user yet");
        assertTrue(matches(set, user, flows));
        assertTrue(set.noalert());
        assertTrue(matches(check, pass, flows));
    }

    @Test
    void thresholds() {
        Thresholds t = new Thresholds();
        Rule limit = rule("alert tcp any any -> any any (threshold:type limit, track by_src, count 2, seconds 60; sid:1;)");
        assertTrue(t.allow(limit, "a", "b", 0));
        assertTrue(t.allow(limit, "a", "b", 1));
        assertFalse(t.allow(limit, "a", "b", 2));
        assertTrue(t.allow(limit, "c", "b", 3), "tracked per source");
        assertTrue(t.allow(limit, "a", "b", 61_000_000_000L), "a new window");
        Rule every = rule("alert tcp any any -> any any (threshold:type threshold, track by_dst, count 3, seconds 60; sid:2;)");
        assertFalse(t.allow(every, "a", "b", 0));
        assertFalse(t.allow(every, "a", "b", 1));
        assertTrue(t.allow(every, "a", "b", 2));
        Rule filter = rule("alert tcp any any -> any any (detection_filter:track by_src, count 2, seconds 60; sid:3;)");
        assertFalse(t.allow(filter, "a", "b", 0));
        assertFalse(t.allow(filter, "a", "b", 1));
        assertTrue(t.allow(filter, "a", "b", 2));
    }

    @Test
    void theIndexOnlyChecksRulesWhosePatternAppears() {
        List<Rule> rules = List.of(
                rule("alert tcp any any -> any any (content:\"mining.subscribe\"; sid:1;)"),
                rule("alert tcp any any -> any any (content:\"a\"; content:\"LONGERPATTERN\"; nocase; sid:2;)"),
                rule("alert tcp any any -> any any (flags:S; sid:3;)"),
                rule("alert udp any any -> any any (sid:4;)"));
        RuleIndex index = new RuleIndex(rules);
        Packet p = Decoder.decode(http("xx longerpattern yy"), 0, Decoder.Link.AUTO);
        List<Long> sids = index.candidates(new Inspection(p, null)).stream().map(Rule::sid).toList();
        assertEquals(List.of(2L, 3L), sids, "pattern found case-insensitively, plus the content-free TCP rule");
    }
}
