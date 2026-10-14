package com.terrascope.ids.rules;

import java.util.List;

/**
 * A parsed rule that TerraScope can run. Immutable.
 *
 * @param protocol      which packets it applies to
 * @param bidirectional {@code <>}: either direction
 * @param matches       payload tests in rule order
 * @param flow          {@code flow:} constraints; {@link Flow#NONE} when absent
 * @param flags         TCP flags constraint, or null
 * @param dsize         payload size constraint, or null
 * @param urilen        HTTP URI length constraint, or null
 * @param itype         ICMP type constraint, or null
 * @param icode         ICMP code constraint, or null
 * @param ttl           TTL constraint, or null
 * @param ipProto       IP protocol number, or -1
 * @param flowbits      flowbits operations in order
 * @param threshold     threshold or detection_filter, or null
 * @param noalert       {@code flowbits:noalert}: sets bits but never alerts
 * @param priority      1 (high) … 4; from {@code priority} or the class
 * @param category      the class's description, e.g. "Policy violation"
 * @param text          the rule as written
 * @param setId         the rule set it came from
 */
public record Rule(String action, Protocol protocol, AddressSet source, PortSet sourcePorts, boolean bidirectional,
                   AddressSet destination, PortSet destinationPorts, List<Match> matches, Flow flow, Flags flags,
                   Range dsize, Range urilen, Range itype, Range icode, Range ttl, int ipProto, List<Flowbit> flowbits,
                   Threshold threshold, boolean noalert, long sid, int rev, String msg, String classtype, int priority,
                   String category, String text, String setId) {

    public Rule {
        matches = List.copyOf(matches);
        flowbits = List.copyOf(flowbits);
    }

    public enum Protocol { IP, TCP, UDP, ICMP, HTTP, DNS, TLS }

    /** {@code flow:} keywords that TerraScope evaluates. */
    public record Flow(boolean toServer, boolean toClient, boolean established, boolean notEstablished) {
        public static final Flow NONE = new Flow(false, false, false, false);
    }

    /**
     * {@code flags:}: {@code mode} is '=' (exactly these, apart from ignored bits), '+' (at least),
     * '*' (any of), '!' (none of); {@code ignore} bits are left out of the comparison.
     */
    public record Flags(int bits, char mode, int ignore) {
        public boolean matches(int flags) {
            if (flags < 0) {
                return false;
            }
            int f = flags & ~ignore & 0xFF;
            return switch (mode) {
                case '+' -> (f & bits) == bits;
                case '*' -> (f & bits) != 0;
                case '!' -> (f & bits) == 0;
                default -> f == bits;
            };
        }
    }

    /** A number test: {@code n}, {@code <n}, {@code >n}, {@code <=n}, {@code >=n}, {@code n<>m} (exclusive). */
    public record Range(long low, long high, boolean lowInclusive, boolean highInclusive) {
        public boolean contains(long value) {
            boolean aboveLow = lowInclusive ? value >= low : value > low;
            boolean belowHigh = highInclusive ? value <= high : value < high;
            return aboveLow && belowHigh;
        }

        public static Range parse(String text) {
            String t = text.replace(" ", "");
            try {
                if (t.contains("<>")) {
                    String[] parts = t.split("<>");
                    return new Range(Long.parseLong(parts[0]), Long.parseLong(parts[1]), false, false);
                }
                if (t.startsWith("<=")) {
                    return new Range(Long.MIN_VALUE, Long.parseLong(t.substring(2)), true, true);
                }
                if (t.startsWith(">=")) {
                    return new Range(Long.parseLong(t.substring(2)), Long.MAX_VALUE, true, true);
                }
                if (t.startsWith("<")) {
                    return new Range(Long.MIN_VALUE, Long.parseLong(t.substring(1)), true, false);
                }
                if (t.startsWith(">")) {
                    return new Range(Long.parseLong(t.substring(1)), Long.MAX_VALUE, false, true);
                }
                if (t.startsWith("!")) {
                    throw new IllegalArgumentException("negated number tests are not supported");
                }
                long n = Long.parseLong(t.startsWith("=") ? t.substring(1) : t);
                return new Range(n, n, true, true);
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                throw new IllegalArgumentException("not a number test: " + text);
            }
        }
    }

    /** {@code flowbits:set|unset|toggle|isset|isnotset,name}; names may be joined with {@code |} (any) or {@code &} (all). */
    public record Flowbit(String operation, List<String> names, boolean all) {
        public Flowbit {
            names = List.copyOf(names);
        }
    }

    /**
     * {@code threshold} ({@code limit}, {@code threshold}, {@code both}) or {@code detection_filter}
     * (type "filter"): {@code count} within {@code seconds}, tracked by source or destination.
     */
    public record Threshold(String type, boolean bySource, int count, int seconds) {
    }
}
