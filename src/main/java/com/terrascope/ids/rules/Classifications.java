package com.terrascope.ids.rules;

import java.util.Map;

/** Suricata's classification.config: a class's description and default priority (1 high … 4). */
public final class Classifications {

    public record Classification(String description, int priority) {
    }

    private static final Map<String, Classification> CLASSES = Map.ofEntries(
            Map.entry("not-suspicious", new Classification("Not suspicious traffic", 3)),
            Map.entry("unknown", new Classification("Unknown traffic", 3)),
            Map.entry("bad-unknown", new Classification("Potentially bad traffic", 2)),
            Map.entry("attempted-recon", new Classification("Attempted information leak", 2)),
            Map.entry("successful-recon-limited", new Classification("Information leak", 2)),
            Map.entry("successful-recon-largescale", new Classification("Large-scale information leak", 2)),
            Map.entry("attempted-dos", new Classification("Attempted denial of service", 2)),
            Map.entry("successful-dos", new Classification("Denial of service", 2)),
            Map.entry("attempted-user", new Classification("Attempted user privilege gain", 1)),
            Map.entry("unsuccessful-user", new Classification("Unsuccessful user privilege gain", 1)),
            Map.entry("successful-user", new Classification("Successful user privilege gain", 1)),
            Map.entry("attempted-admin", new Classification("Attempted administrator privilege gain", 1)),
            Map.entry("successful-admin", new Classification("Successful administrator privilege gain", 1)),
            Map.entry("rpc-portmap-decode", new Classification("Decode of an RPC query", 2)),
            Map.entry("shellcode-detect", new Classification("Executable code detected", 1)),
            Map.entry("string-detect", new Classification("A suspicious string was detected", 3)),
            Map.entry("suspicious-filename-detect", new Classification("A suspicious filename was detected", 2)),
            Map.entry("suspicious-login", new Classification("An attempted login using a suspicious username", 2)),
            Map.entry("system-call-detect", new Classification("A system call was detected", 2)),
            Map.entry("tcp-connection", new Classification("A TCP connection was detected", 4)),
            Map.entry("trojan-activity", new Classification("A network Trojan was detected", 1)),
            Map.entry("unusual-client-port-connection", new Classification("A client was using an unusual port", 2)),
            Map.entry("network-scan", new Classification("Detection of a network scan", 3)),
            Map.entry("denial-of-service", new Classification("Detection of a denial of service attack", 2)),
            Map.entry("non-standard-protocol", new Classification("Detection of a non-standard protocol or event", 2)),
            Map.entry("protocol-command-decode", new Classification("Generic protocol command decode", 3)),
            Map.entry("web-application-activity", new Classification("Access to a potentially vulnerable web application", 2)),
            Map.entry("web-application-attack", new Classification("Web application attack", 1)),
            Map.entry("misc-activity", new Classification("Misc activity", 3)),
            Map.entry("misc-attack", new Classification("Misc attack", 2)),
            Map.entry("icmp-event", new Classification("Generic ICMP event", 3)),
            Map.entry("inappropriate-content", new Classification("Inappropriate content was detected", 1)),
            Map.entry("policy-violation", new Classification("Potential corporate privacy violation", 1)),
            Map.entry("default-login-attempt", new Classification("Attempt to log in with a default username and password", 2)),
            Map.entry("targeted-activity", new Classification("Targeted malicious activity was detected", 1)),
            Map.entry("exploit-kit", new Classification("Exploit kit activity detected", 1)),
            Map.entry("external-ip-check", new Classification("Device retrieving external IP address", 2)),
            Map.entry("domain-c2", new Classification("Domain observed used for command and control", 1)),
            Map.entry("pup-activity", new Classification("Possibly unwanted program detected", 2)),
            Map.entry("credential-theft", new Classification("Successful credential theft detected", 1)),
            Map.entry("social-engineering", new Classification("Possible social engineering attempted", 2)),
            Map.entry("coin-mining", new Classification("Crypto currency mining activity detected", 2)),
            Map.entry("command-and-control", new Classification("Malware command and control activity detected", 1)));

    private Classifications() {
    }

    /** Unknown classes read as "Unknown traffic", priority 3. */
    public static Classification of(String classtype) {
        if (classtype == null) {
            return new Classification("", 3);
        }
        return CLASSES.getOrDefault(classtype, new Classification(classtype.replace('-', ' '), 3));
    }
}
