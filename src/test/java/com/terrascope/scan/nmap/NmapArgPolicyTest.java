package com.terrascope.scan.nmap;

import com.terrascope.scan.Fixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NmapArgPolicyTest {

    static final Map<String, Set<String>> SCRIPTS = NmapArgPolicy.parseScriptDatabase("""
            Entry { filename = "http-title.nse", categories = { "default", "discovery", "safe", } }
            Entry { filename = "ssh-hostkey.nse", categories = { "default", "discovery", "safe", } }
            Entry { filename = "banner.nse", categories = { "discovery", "safe", } }
            Entry { filename = "smb-brute.nse", categories = { "brute", "intrusive", } }
            Entry { filename = "whois-ip.nse", categories = { "discovery", "external", "safe", } }
            Entry { filename = "http-vuln-x.nse", categories = { "safe", "vuln", } }
            Entry { filename = "broadcast-ping.nse", categories = { "broadcast", "discovery", "safe", } }
            Entry { filename = "snmp-info.nse", categories = { "default", "version", "safe", } }
            """);

    private final NmapArgPolicy policy = new NmapArgPolicy(SCRIPTS);

    private static List<String> args(String line) {
        return Arrays.asList(line.split(" "));
    }

    @Test
    void scriptDatabaseParser() {
        assertEquals(8, SCRIPTS.size());
        assertEquals(Set.of("default", "discovery", "safe"), SCRIPTS.get("http-title"));
        assertEquals(Set.of("brute", "intrusive"), SCRIPTS.get("smb-brute"));
        assertTrue(NmapArgPolicy.parseScriptDatabase("garbage { without entries").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "-sT", "-sS -sV --version-light", "-sU", "-PE -PP -PM", "-Pn -n -T4 --open --reason", "-T0", "-R -r",
            "--max-retries 2 --host-timeout 30s --scan-delay 10ms --max-rtt-timeout 1.5s", "--max-retries=0",
            "--max-rate 300", "--max-rate=2000", "--version-intensity 0", "--version-all", "--max-hostgroup 16",
            "--min-hostgroup 4", "--max-parallelism 10", "--max-os-tries 2", "--ttl 64", "--initial-rtt-timeout 500ms",
            "-O --osscan-limit --osscan-guess", "-PS22,80,443", "-PA", "-PU53", "-PY", "-e eth0",
            "--dns-servers 192.168.1.1,192.168.1.2", "--system-dns",
            "--script http-title", "--script http-title,ssh-hostkey,banner", "--script=snmp-info",
            "--script-timeout 30s", "--traceroute", "--unprivileged", "--defeat-rst-ratelimit"})
    void allowed(String line) {
        assertEquals(args(line), policy.validate(args(line)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // writing files, or taking over the output
            "-oN out.txt", "-oG out.txt", "-oX out.xml", "-oX -", "-oA scan", "-oS x", "-oNout.txt", "-oAscan", "-oA=scan",
            "-oX=-", "--append-output", "--stylesheet x.xsl", "--webxml", "--no-stylesheet", "--stats-every 1s", "-v",
            "-vv", "-d", "-d9", "--noninteractive",
            // reading files, or foreign code
            "-iL targets.txt", "-iLtargets.txt", "--excludefile x", "--resume x.xml", "--datadir x", "--datadir=x",
            "--datad x", "-datadir x", "--servicedb x", "--versiondb x", "--script-args-file x", "--script-args a=b",
            "--script-updatedb", "--script x.nse", "--script ./x", "--script scripts/http-title", "--script http-*",
            "--script http-title.nse", "--script not-installed", "--script smb-brute", "--script whois-ip",
            "--script http-vuln-x", "--script broadcast-ping", "--script default", "--script safe", "--script discovery",
            "--script=all", "--script", "--script http-title,smb-brute", "--script http-title,", "--script ,http-title",
            "-sC", "-A", "--script-trace", "--packet-trace", "--script-help x", "--scr http-title",
            // what the request already says: ports, ping sweep, address family
            "-p 22,80,443", "-p 1-1024", "-p -", "-p-", "-p22,80", "-p T:80,U:53", "--top-ports 100", "--top-ports=100",
            "-F", "-sn", "-6",
            // targets smuggled in
            "192.168.1.1", "scanme.example", "-sT 10.0.0.1", "-iR 10", "--exclude 10.0.0.1", "--", "-- -oX x", "@file",
            // spoofing, evasion, privilege overrides
            "-S 10.0.0.1", "-D RND:5", "--spoof-mac 0", "--proxies http://x", "--data-length 10", "--badsum", "-f",
            "--mtu 8", "-g 53", "--source-port 53", "-sI zombie", "-b x", "--privileged", "--ip-options R",
            "--send-eth", "--send-ip",
            // a forced pace
            "-T5", "--min-rate 50", "--min-rate=1", "--min-parallelism 100", "--max-rate 2001", "--max-rate 5001",
            // combined short options and abbreviations
            "-sTV", "-sSU", "-PnT4", "-Pn-oX", "--op", "--max-ret 1",
            // values out of range or malformed
            "--max-rate 0", "--max-rate -1", "--max-rate abc", "--max-rate=", "--max-retries 11",
            "--version-intensity 10", "--host-timeout 5x", "--host-timeout", "-e eth0;x", "-e -oX",
            "--dns-servers 1.2.3.4;x", "--dns-servers 999", "-T6", "-T", "-sX", "-sZ", "--ttl 256",
            // other modes
            "-h", "--help", "-V", "--version", "--iflist", "--interactive",
            // unknown
            "--no-such-option", "-Z", "-"})
    void rejected(String line) {
        NmapArgPolicy.RejectedException e =
                assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(args(line)), line);
        assertFalse(e.getMessage().isBlank());
        assertFalse(e.reason().isBlank());
    }

    @Test
    void charactersThatMatterToShellsOrWindowsCommandLinesAreRefusedEverywhere() {
        for (String bad : new String[] {" ", "\"", "'", "`", "\\", "/", "|", "&", ";", "<", ">", "^", "%", "$", "!", "*",
                "?", "(", ")", "@", "#", "~", "[", "{", "\n", "\r", "\t", "\u0000", "\u001b", "é", "–", "−",
                "​", "‮"}) {
            assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("-e", "eth0" + bad)),
                    "in value: [" + bad + "]");
            assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("-sT" + bad)),
                    "in flag: [" + bad + "]");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"–oX", "—oX", "−oX", "‐sT", "﹣sT", "－sT"})
    void unicodeDashesAreNoDashes(String argument) {
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of(argument)));
    }

    @Test
    void aValueCannotCarryASecondOption() {
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("--max-retries", "1 -oN x")));
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("--max-rate", "10 --datadir x")));
        assertThrows(NmapArgPolicy.RejectedException.class,
                () -> policy.validate(List.of("--script", "http-title --script-args x=y")));
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("--max-retries", "-oN")));
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("-e", "--datadir")));
    }

    @Test
    void emptyAndOversizedInput() {
        assertEquals(List.of(), policy.validate(List.of()));
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("")));
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(Collections.nCopies(41, "-n")));
        assertEquals(40, policy.validate(Collections.nCopies(40, "-n")).size());
        assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(List.of("--max-rate", "1".repeat(400))));
        NmapArgPolicy.RejectedException nothing = assertThrows(NmapArgPolicy.RejectedException.class,
                () -> policy.validate(Collections.singletonList(null)));
        assertEquals(0, nothing.index());
    }

    @Test
    void rejectionNamesTheArgumentItsIndexAndTheReason() {
        NmapArgPolicy.RejectedException e =
                assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(args("-sT -oN x.txt")));
        assertEquals("-oN", e.argument());
        assertEquals(1, e.index());
        assertTrue(e.getMessage().contains("writes files"), e.getMessage());
        e = assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(args("--datad x")));
        assertTrue(e.getMessage().contains("--datadir"), e.getMessage());
        e = assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(args("-n --max-rate 9000")));
        assertEquals("9000", e.argument(), "a bad value is named, at its own index");
        assertEquals(2, e.index());
        e = assertThrows(NmapArgPolicy.RejectedException.class, () -> policy.validate(Collections.nCopies(41, "-n")));
        assertEquals(-1, e.index(), "the list as a whole");
    }

    @Test
    void safeScriptsExpandsACategoryIntoCheckedNames() {
        assertEquals(List.of("http-title", "snmp-info", "ssh-hostkey"), policy.safeScripts("default"));
        assertEquals(List.of("banner", "http-title", "ssh-hostkey"), policy.safeScripts("discovery"));
        List<String> accepted = policy.validate(List.of("--script", String.join(",", policy.safeScripts("default"))));
        assertEquals(policy.safeScripts("default"), List.of(accepted.get(1).split(",")));
        assertTrue(new NmapArgPolicy(Map.of()).safeScripts("default").isEmpty(), "without nmap there are no scripts");
    }

    @Test
    void withoutNmapNoScriptCanBeNamed() {
        assertThrows(NmapArgPolicy.RejectedException.class,
                () -> new NmapArgPolicy(Map.of()).validate(List.of("--script", "http-title")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "privileges/unpriv-sS.stderr.txt         | 1  | false | NEEDS_PRIVILEGES",
            "privileges/unpriv-sU.stderr.txt         | 1  | false | NEEDS_PRIVILEGES",
            "privileges/unpriv-sA.stderr.txt         | 1  | false | NEEDS_PRIVILEGES",
            "privileges/unpriv-O.stderr.txt          | 1  | false | NEEDS_PRIVILEGES",
            "privileges/unpriv-traceroute.stderr.txt | 1  | true  | NEEDS_PRIVILEGES",
            "privileges/unpriv-PE.stderr.txt         | 0  | false | COMPLETED",
            "privileges/bad-option.stderr.txt        | -1 | false | BAD_ARGUMENTS",
            "privileges/bad-target.stderr.txt        | 0  | false | COMPLETED",
            "nmap-sn-localhost.stderr.txt            | 0  | false | COMPLETED"})
    void recordedFailuresAreClassified(String stderr, int exitCode, boolean errorInXml, NmapProcess.Ending expected) {
        assertEquals(expected,
                NmapProcess.classify(exitCode, Fixtures.utf8("nmap/" + stderr), false, false, errorInXml));
    }

    @Test
    void failureClassification() {
        assertEquals(NmapProcess.Ending.FAILED, NmapProcess.classify(1,
                "Ports specified must be between 0 and 65535 inclusive\nQUITTING!", false, false, true));
        assertEquals(NmapProcess.Ending.FAILED, NmapProcess.classify(0, "", false, false, true),
                "an error in the XML is a failure even with exit code 0");
        assertEquals(NmapProcess.Ending.FAILED, NmapProcess.classify(3, "", false, false, false));
        assertEquals(NmapProcess.Ending.CANCELLED, NmapProcess.classify(1, "", true, false, false));
        assertEquals(NmapProcess.Ending.TIMED_OUT, NmapProcess.classify(1, "", true, true, false));
        assertEquals(NmapProcess.Ending.CANCELLED,
                NmapProcess.classify(1, "You requested a scan type which requires root privileges.", true, false, false),
                "what nmap says after it was cancelled does not matter");
    }
}
