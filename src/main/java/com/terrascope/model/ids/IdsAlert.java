package com.terrascope.model.ids;

import java.time.Instant;
import java.util.Objects;

/**
 * Something the intrusion detection noticed: a rule matched or a detector saw a pattern. Repeats of
 * the same alert between the same two hosts are folded into one, counted.
 *
 * @param key           identity for folding: the rule or detector, and the two endpoints
 * @param origin        a rule or a behavioural detector
 * @param sid           the rule's signature id; detectors use 9 000 000 and up
 * @param signature     what it means, e.g. "Password sent in plain text (FTP)"
 * @param category      the rule's class, e.g. "Policy violation"
 * @param severity      how much it matters
 * @param protocol      "TCP", "UDP", "ICMP", "ARP", …
 * @param source        the address that sent the packet (or the suspicious party, for detectors)
 * @param sourcePort    -1 when none
 * @param destination   the address it went to; empty when not one host
 * @param destinationPort -1 when none
 * @param firstSeen     the first occurrence
 * @param lastSeen      the latest occurrence
 * @param count         occurrences folded into this alert
 * @param evidence      what was seen, readable text; passwords and tokens are masked
 * @param rule          the rule text, or how the detector decided
 * @param advice        what to do about it, in plain words; may be empty
 */
public record IdsAlert(String key, Origin origin, long sid, String signature, String category, Severity severity,
                       String protocol, String source, int sourcePort, String destination, int destinationPort,
                       Instant firstSeen, Instant lastSeen, long count, String evidence, String rule, String advice) {

    public enum Origin { RULE, DETECTOR }

    /** From Suricata priorities: 1 high, 2 medium, 3 low, 4 and up information. */
    public enum Severity {
        HIGH("High"), MEDIUM("Medium"), LOW("Low"), INFO("Information");

        private final String label;

        Severity(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static Severity ofPriority(int priority) {
            return switch (priority) {
                case 1 -> HIGH;
                case 2 -> MEDIUM;
                case 3 -> LOW;
                default -> INFO;
            };
        }
    }

    public IdsAlert {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(origin, "origin");
        signature = Objects.requireNonNullElse(signature, "");
        category = Objects.requireNonNullElse(category, "");
        Objects.requireNonNull(severity, "severity");
        protocol = Objects.requireNonNullElse(protocol, "");
        source = Objects.requireNonNullElse(source, "");
        destination = Objects.requireNonNullElse(destination, "");
        Objects.requireNonNull(firstSeen, "firstSeen");
        Objects.requireNonNull(lastSeen, "lastSeen");
        count = Math.max(1, count);
        evidence = Objects.requireNonNullElse(evidence, "");
        rule = Objects.requireNonNullElse(rule, "");
        advice = Objects.requireNonNullElse(advice, "");
    }

    /** The same alert seen again at {@code at}. */
    public IdsAlert again(Instant at, String newEvidence) {
        return new IdsAlert(key, origin, sid, signature, category, severity, protocol, source, sourcePort, destination,
                destinationPort, firstSeen, at.isAfter(lastSeen) ? at : lastSeen, count + 1,
                newEvidence == null || newEvidence.isEmpty() ? evidence : newEvidence, rule, advice);
    }
}
