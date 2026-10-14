package com.terrascope.ids.rules;

import com.terrascope.ids.packet.Packet;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

/**
 * Decides whether a rule matches a packet: header (protocol, addresses, ports, direction), packet
 * tests (flow, flags, sizes, ICMP, TTL), flowbits conditions, then the payload tests per buffer in
 * rule order with Suricata's positioning: {@code offset}/{@code depth} absolute, {@code distance}/
 * {@code within} after the previous match, with backtracking over earlier matches (bounded).
 * Flowbit changes are applied only when the whole rule matched. Stateless apart from the flow.
 */
public final class RuleMatcher {

    /** Upper bound on match attempts per rule and packet, so a hostile payload cannot stall the engine. */
    static final int BUDGET = 2_000;

    private RuleMatcher() {
    }

    public static boolean matches(Rule rule, Inspection in) {
        Packet p = in.packet;
        if (!protocol(rule.protocol(), p) || !endpoints(rule, p)) {
            return false;
        }
        if (!packetTests(rule, in)) {
            return false;
        }
        if (!flowbitConditions(rule, in)) {
            return false;
        }
        if (!payload(rule, in)) {
            return false;
        }
        applyFlowbits(rule, in);
        return true;
    }

    static boolean protocol(Rule.Protocol protocol, Packet p) {
        return switch (protocol) {
            case IP -> p.ip();
            case TCP -> p.tcp();
            case UDP -> p.udp();
            case ICMP -> p.icmp();
            case HTTP -> p.tcp() && p.http();
            case DNS -> p.dns;
            case TLS -> p.tcp() && p.tlsClientHello;
        };
    }

    static boolean endpoints(Rule r, Packet p) {
        boolean forward = r.sourcePorts().matches(p.sourcePort) && r.destinationPorts().matches(p.destinationPort)
                && r.source().matches(p.sourceBytes) && r.destination().matches(p.destinationBytes);
        if (forward || !r.bidirectional()) {
            return forward;
        }
        return r.sourcePorts().matches(p.destinationPort) && r.destinationPorts().matches(p.sourcePort)
                && r.source().matches(p.destinationBytes) && r.destination().matches(p.sourceBytes);
    }

    private static boolean packetTests(Rule r, Inspection in) {
        Packet p = in.packet;
        Rule.Flow f = r.flow();
        if (f != Rule.Flow.NONE) {
            if (in.position == null) {
                return false;
            }
            if (f.toServer() && !in.position.toServer() || f.toClient() && in.position.toServer()) {
                return false;
            }
            if (f.established() && !in.position.flow().established()
                    || f.notEstablished() && in.position.flow().established()) {
                return false;
            }
        }
        if (r.flags() != null && (!p.tcp() || !r.flags().matches(p.tcpFlags))) {
            return false;
        }
        if (r.dsize() != null && !r.dsize().contains(p.payloadLength)) {
            return false;
        }
        if (r.urilen() != null && (p.httpUri == null || !r.urilen().contains(p.httpUri.length()))) {
            return false;
        }
        if (r.itype() != null && (p.icmpType < 0 || !r.itype().contains(p.icmpType))) {
            return false;
        }
        if (r.icode() != null && (p.icmpCode < 0 || !r.icode().contains(p.icmpCode))) {
            return false;
        }
        if (r.ttl() != null && (p.ttl < 0 || !r.ttl().contains(p.ttl))) {
            return false;
        }
        return r.ipProto() < 0 || p.protocol == r.ipProto();
    }

    private static boolean flowbitConditions(Rule r, Inspection in) {
        for (Rule.Flowbit bit : r.flowbits()) {
            boolean check = bit.operation().equals("isset") || bit.operation().equals("isnotset");
            if (!check) {
                continue;
            }
            if (in.position == null) {
                return false;
            }
            var bits = in.position.flow().bits();
            boolean set = bit.all() ? bits.containsAll(bit.names()) : bit.names().stream().anyMatch(bits::contains);
            if (bit.operation().equals("isset") != set) {
                return false;
            }
        }
        return true;
    }

    private static void applyFlowbits(Rule r, Inspection in) {
        if (in.position == null) {
            return;
        }
        var bits = in.position.flow().bits();
        for (Rule.Flowbit bit : r.flowbits()) {
            for (String name : bit.names()) {
                switch (bit.operation()) {
                    case "set" -> bits.add(name);
                    case "unset" -> bits.remove(name);
                    case "toggle" -> {
                        if (!bits.remove(name)) {
                            bits.add(name);
                        }
                    }
                    default -> {
                    }
                }
            }
        }
    }

    private static boolean payload(Rule r, Inspection in) {
        if (r.matches().isEmpty()) {
            return true;
        }
        Map<Buffer, List<Match>> byBuffer = new EnumMap<>(Buffer.class);
        for (Match m : r.matches()) {
            byBuffer.computeIfAbsent(m.buffer(), b -> new ArrayList<>()).add(m);
        }
        for (Map.Entry<Buffer, List<Match>> entry : byBuffer.entrySet()) {
            byte[] data = in.buffer(entry.getKey());
            if (data == null) {
                return false;
            }
            int[] budget = {BUDGET};
            if (!sequence(entry.getValue(), 0, data, 0, budget, in, entry.getKey())) {
                return false;
            }
        }
        return true;
    }

    /** Whether matches {@code i…} hold in {@code data} after a previous match that ended at {@code previousEnd}. */
    private static boolean sequence(List<Match> ms, int i, byte[] data, int previousEnd, int[] budget, Inspection in,
                                    Buffer buffer) {
        if (i == ms.size()) {
            return true;
        }
        if (--budget[0] < 0) {
            return false;
        }
        Match m = ms.get(i);
        switch (m) {
            case Match.Content c -> {
                int[] window = window(c, previousEnd, data.length);
                int length = c.pattern().length;
                if (c.negated()) {
                    if (find(data, c.pattern(), c.nocase(), window[0], window[1]) >= 0) {
                        return false;
                    }
                    return sequence(ms, i + 1, data, previousEnd, budget, in, buffer);
                }
                int from = window[0];
                while (true) {
                    int at = find(data, c.pattern(), c.nocase(), from, window[1]);
                    if (at < 0) {
                        return false;
                    }
                    if (!c.endsWith() || at + length == data.length) {
                        if (sequence(ms, i + 1, data, at + length, budget, in, buffer)) {
                            // Set on the way out, so the rule's first content wins.
                            in.evidenceAt = at;
                            in.evidenceBuffer = buffer;
                            return true;
                        }
                    }
                    if (c.startsWith() || --budget[0] < 0) {
                        return false;
                    }
                    from = at + 1;
                }
            }
            case Match.Pcre x -> {
                String text = new String(data, StandardCharsets.ISO_8859_1);
                int start = x.relative() ? Math.min(previousEnd, text.length()) : 0;
                Matcher matcher = x.pattern().matcher(text);
                matcher.region(start, text.length());
                if (x.negated()) {
                    return !matcher.find() && sequence(ms, i + 1, data, previousEnd, budget, in, buffer);
                }
                while (matcher.find()) {
                    if (sequence(ms, i + 1, data, matcher.end(), budget, in, buffer)) {
                        return true;
                    }
                    if (--budget[0] < 0) {
                        return false;
                    }
                }
                return false;
            }
            case Match.IsDataAt d -> {
                int position = d.relative() ? previousEnd + d.position() : d.position();
                boolean present = position >= 0 && position < data.length;
                return present != d.negated() && sequence(ms, i + 1, data, previousEnd, budget, in, buffer);
            }
        }
    }

    /** [start, end): where the content may lie, following Suricata. */
    static int[] window(Match.Content c, int previousEnd, int length) {
        int start;
        int end;
        if (c.startsWith()) {
            start = 0;
            end = Math.min(length, c.pattern().length);
        } else if (c.relative()) {
            int distance = Math.max(0, c.distance());
            start = previousEnd + distance;
            end = c.within() >= 0 ? previousEnd + distance + c.within() : length;
        } else {
            start = Math.max(0, c.offset());
            end = c.depth() >= 0 ? start + c.depth() : length;
        }
        return new int[]{Math.min(start, length), Math.min(end, length)};
    }

    /** First index where {@code pattern} lies entirely within [from, to), or -1. */
    static int find(byte[] data, byte[] pattern, boolean nocase, int from, int to) {
        int last = Math.min(to, data.length) - pattern.length;
        outer:
        for (int i = Math.max(0, from); i <= last; i++) {
            for (int j = 0; j < pattern.length; j++) {
                byte a = data[i + j];
                byte b = pattern[j];
                if (a != b && (!nocase || lower(a) != lower(b))) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static int lower(byte b) {
        return b >= 'A' && b <= 'Z' ? b + 32 : b;
    }
}
