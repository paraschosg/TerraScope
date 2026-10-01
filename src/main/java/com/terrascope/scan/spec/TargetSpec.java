package com.terrascope.scan.spec;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed, validated and normalised target specification. Parsing is pure logic: no lookup, no
 * I/O. Host names are validated here and resolved later by the scan service.
 *
 * <pre>
 *   192.168.1.7                   one address
 *   192.168.1.0/24                CIDR block; the network and broadcast address of blocks up to
 *                                 /30 are left out (see {@link Options})
 *   192.168.1.10-50               range in the last part
 *   192.168.1-3.10-20             range in any part
 *   192.168.1.10-192.168.2.20     address range
 *   ::1   [fe80::1]               one IPv6 address (IPv6 ranges are not supported)
 *   nas.local                     host name
 *   a, b; c d                     lists, separated by commas, semicolons or blanks
 *   !192.168.1.1  !printer.local  exclusion
 * </pre>
 */
public final class TargetSpec {

    /** A /16: enough for every home or small office network, small enough to refuse a mistyped /8. */
    public static final int DEFAULT_MAX_TARGETS = 65_536;
    /** No option raises the cap beyond this (a /12). */
    public static final int ABSOLUTE_MAX_TARGETS = 1 << 20;

    private static final int MAX_SPEC_LENGTH = 4096;
    private static final int MAX_TOKENS = 512;
    private static final int MAX_TOKEN_LENGTH = 255;
    private static final Pattern TOKEN = Pattern.compile("[^,;\\s]+");

    /**
     * @param maxTargets              most targets a specification may expand to
     * @param skipNetworkAndBroadcast leave out the first and last address of CIDR blocks up to /30
     */
    public record Options(int maxTargets, boolean skipNetworkAndBroadcast) {

        public Options {
            if (maxTargets < 1 || maxTargets > ABSOLUTE_MAX_TARGETS) {
                throw new IllegalArgumentException("maxTargets must be 1.." + ABSOLUTE_MAX_TARGETS);
            }
        }

        public static Options defaults() {
            return new Options(DEFAULT_MAX_TARGETS, true);
        }
    }

    /**
     * A target that is not part of an IPv4 range, with the place it was typed at.
     *
     * @param value    lower-case host name, or canonical IPv6 address
     * @param token    the target exactly as typed
     * @param position 0-based position of the token in the trimmed specification
     */
    public record Typed(String value, String token, int position) {
    }

    private final List<IpRange> ranges;
    private final List<IpRange> excluded;
    private final List<Typed> ipv6;
    private final List<Typed> hostNames;
    private final Set<String> excludedNames;
    private final long ipv4Count;

    private TargetSpec(List<IpRange> ranges, List<IpRange> excluded, List<Typed> ipv6, List<Typed> hostNames,
                       Set<String> excludedNames) {
        this.ranges = List.copyOf(ranges);
        this.excluded = List.copyOf(excluded);
        this.ipv6 = List.copyOf(ipv6);
        this.hostNames = List.copyOf(hostNames);
        this.excludedNames = Set.copyOf(excludedNames);
        this.ipv4Count = ranges.stream().mapToLong(IpRange::size).sum();
    }

    public static TargetSpec parse(String specification) {
        return parse(specification, Options.defaults());
    }

    /** @throws SpecException when the specification cannot be used; it names the token and its position */
    public static TargetSpec parse(String specification, Options options) {
        if (specification == null || specification.isBlank()) {
            throw new SpecException("No target was given.", "Type an address, a name or a range such as 192.168.1.0/24.");
        }
        String text = specification.trim();
        if (text.length() > MAX_SPEC_LENGTH) {
            throw new SpecException("The target list is longer than " + MAX_SPEC_LENGTH + " characters.",
                    "Use ranges or CIDR blocks instead of listing every address.");
        }
        Collector included = new Collector(options, false);
        Collector removed = new Collector(new Options(ABSOLUTE_MAX_TARGETS, false), true);
        int tokens = 0;
        Matcher matcher = TOKEN.matcher(text);
        while (matcher.find()) {
            if (++tokens > MAX_TOKENS) {
                throw new SpecException("More than " + MAX_TOKENS + " targets are listed.",
                        "Use ranges or CIDR blocks, or split the scan.");
            }
            String token = matcher.group();
            int position = matcher.start();
            try {
                if (token.startsWith("!")) {
                    if (token.length() == 1) {
                        throw new SpecException("\"!\" is not followed by a target.",
                                "Write the target to leave out directly after it, like !192.168.1.1.");
                    }
                    removed.add(token.substring(1), token, position);
                } else {
                    included.add(token, token, position);
                }
            } catch (SpecException e) {
                throw e.at(token, position);
            }
        }
        if (tokens == 0) {
            throw new SpecException("No target was given.", "Type an address, a name or a range such as 192.168.1.0/24.");
        }
        if (included.isEmpty()) {
            throw new SpecException("The target list only says what to leave out.",
                    "Add the addresses to scan before the exclusions.");
        }
        return included.minus(removed, options);
    }

    /** Sorted, merged IPv4 ranges with the exclusions taken out. */
    public List<IpRange> ranges() {
        return ranges;
    }

    /** The excluded IPv4 ranges, merged. */
    public List<IpRange> excludedRanges() {
        return excluded;
    }

    /** IPv6 addresses in canonical form, in the order typed, without duplicates. */
    public List<Typed> ipv6() {
        return ipv6;
    }

    /** Lower-case host names that still have to be resolved, in the order typed, without duplicates. */
    public List<Typed> hostNames() {
        return hostNames;
    }

    public long ipv4Count() {
        return ipv4Count;
    }

    /** IPv4 addresses plus IPv6 addresses plus host names. */
    public long count() {
        return ipv4Count + ipv6.size() + hostNames.size();
    }

    public boolean contains(long ipv4) {
        return ranges.stream().anyMatch(range -> range.contains(ipv4));
    }

    /** Whether an address a host name resolved to falls under an exclusion given as address or range. */
    public boolean isExcluded(InetAddress resolved) {
        if (!(resolved instanceof Inet4Address)) {
            return false;
        }
        long value = Ipv4.fromInetAddress(resolved);
        return excluded.stream().anyMatch(range -> range.contains(value));
    }

    public boolean isExcludedName(String hostName) {
        return excludedNames.contains(hostName.toLowerCase(Locale.ROOT));
    }

    /** Walks the IPv4 addresses of merged ranges in ascending order without materialising them. */
    public static Iterable<Long> addressesOf(List<IpRange> mergedRanges) {
        return () -> new Iterator<>() {
            private int index;
            private long next = mergedRanges.isEmpty() ? -1 : mergedRanges.getFirst().start();

            @Override
            public boolean hasNext() {
                return index < mergedRanges.size();
            }

            @Override
            public Long next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                long current = next;
                if (current == mergedRanges.get(index).end()) {
                    index++;
                    next = index < mergedRanges.size() ? mergedRanges.get(index).start() : -1;
                } else {
                    next = current + 1;
                }
                return current;
            }
        };
    }

    /** All IPv4 addresses as text. Bounded by the cap enforced while parsing. */
    public List<String> expandIpv4() {
        List<String> addresses = new ArrayList<>((int) ipv4Count);
        for (long value : addressesOf(ranges)) {
            addresses.add(Ipv4.format(value));
        }
        return addresses;
    }

    @Override
    public String toString() {
        List<String> parts = new ArrayList<>();
        ranges.forEach(range -> parts.add(range.toString()));
        ipv6.forEach(address -> parts.add(address.value()));
        hostNames.forEach(name -> parts.add(name.value()));
        return String.join(",", parts);
    }

    private static final class Collector {

        private final Options options;
        private final boolean exclusions;
        private final List<IpRange> ranges = new ArrayList<>();
        private final Map<String, Typed> names = new LinkedHashMap<>();
        private final Map<String, Typed> ipv6 = new LinkedHashMap<>();

        Collector(Options options, boolean exclusions) {
            this.options = options;
            this.exclusions = exclusions;
        }

        boolean isEmpty() {
            return ranges.isEmpty() && names.isEmpty() && ipv6.isEmpty();
        }

        void add(String target, String token, int position) {
            if (target.length() > MAX_TOKEN_LENGTH) {
                throw new SpecException("A target is longer than " + MAX_TOKEN_LENGTH + " characters.",
                        "Check for a missing comma or blank.");
            }
            if (target.indexOf(':') >= 0 || target.startsWith("[")) {
                addLiteral(parseIpv6(target), token, position);
            } else if (target.indexOf('/') >= 0) {
                ranges.add(parseCidr(target));
            } else if (isNumericForm(target)) {
                parseNumeric(target);
            } else {
                String name = parseHostName(target);
                names.putIfAbsent(name, new Typed(name, token, position));
            }
        }

        TargetSpec minus(Collector removed, Options limits) {
            List<IpRange> removedRanges = IpRange.merge(removed.ranges);
            List<IpRange> kept = IpRange.subtract(IpRange.merge(ranges), removedRanges);
            List<Typed> keptNames = names.values().stream()
                    .filter(name -> !removed.names.containsKey(name.value())).toList();
            List<Typed> keptIpv6 = ipv6.values().stream()
                    .filter(address -> !removed.ipv6.containsKey(address.value())).toList();

            long total = kept.stream().mapToLong(IpRange::size).sum() + keptNames.size() + keptIpv6.size();
            if (total == 0) {
                throw new SpecException("Every target is excluded, so nothing is left to scan.",
                        "Remove an exclusion or add more targets.");
            }
            if (total > limits.maxTargets()) {
                throw new SpecException(String.format(Locale.ROOT,
                        "The targets expand to %,d addresses; the limit is %,d.", total, limits.maxTargets()),
                        "Scan a smaller range, or split it into several scans.");
            }
            return new TargetSpec(kept, removedRanges, keptIpv6, keptNames, removed.names.keySet());
        }

        private void addLiteral(InetAddress address, String token, int position) {
            if (address instanceof Inet4Address) {
                ranges.add(IpRange.single(Ipv4.fromInetAddress(address)));
            } else {
                String canonical = Addresses.canonical(address);
                ipv6.putIfAbsent(canonical, new Typed(canonical, token, position));
            }
        }

        private IpRange parseCidr(String target) {
            int slash = target.indexOf('/');
            String address = target.substring(0, slash);
            String prefixText = target.substring(slash + 1);
            if (!isNumericForm(address) || address.indexOf('-') >= 0) {
                throw new SpecException("\"" + target + "\" is not a CIDR block.",
                        "Write an IPv4 address before the slash, like 192.168.1.0/24.");
            }
            long value = Ipv4.parse(address);
            boolean prefixIsNumber = !prefixText.isEmpty() && prefixText.length() <= 2
                    && prefixText.chars().allMatch(c -> c >= '0' && c <= '9');
            int prefix = prefixIsNumber ? Integer.parseInt(prefixText) : -1;
            if (prefix < 0 || prefix > 32) {
                throw new SpecException("\"" + target + "\" has no valid prefix length.",
                        "The number after the slash must be 0 to 32.");
            }
            long network = Ipv4.network(value, prefix);
            long broadcast = Ipv4.broadcast(value, prefix);
            requireWithinCap(broadcast - network + 1, target);
            if (!exclusions && options.skipNetworkAndBroadcast() && prefix <= 30) {
                return new IpRange(network + 1, broadcast - 1);
            }
            return new IpRange(network, broadcast);
        }

        private void parseNumeric(String target) {
            int dash = target.indexOf('-');
            if (dash < 0) {
                ranges.add(IpRange.single(Ipv4.parse(target)));
                return;
            }
            String left = target.substring(0, dash);
            String right = target.substring(dash + 1);
            if (count(left, '.') == 3 && count(right, '.') == 3 && right.indexOf('-') < 0) {
                long first = Ipv4.parse(left);
                long last = Ipv4.parse(right);
                if (first > last) {
                    throw new SpecException("\"" + target + "\" runs backwards.",
                            "Put the lower address first.");
                }
                requireWithinCap(last - first + 1, target);
                ranges.add(new IpRange(first, last));
                return;
            }
            parsePartRanges(target);
        }

        /** 192.168.1.10-50 and 192.168.1-3.1-254: a range in any of the four parts. */
        private void parsePartRanges(String target) {
            String[] parts = target.split("\\.", -1);
            if (parts.length != 4) {
                throw new SpecException("\"" + target + "\" is not an address or a range.",
                        "An address has four parts, like 192.168.1.20.");
            }
            int[] low = new int[4];
            int[] high = new int[4];
            long total = 1;
            for (int i = 0; i < 4; i++) {
                String part = parts[i];
                int dash = part.indexOf('-');
                if (dash < 0) {
                    low[i] = Ipv4.octet(part, target);
                    high[i] = low[i];
                } else {
                    String from = part.substring(0, dash);
                    String to = part.substring(dash + 1);
                    if (to.indexOf('-') >= 0 || (from.isEmpty() && to.isEmpty())) {
                        throw new SpecException("\"" + target + "\" has a range that cannot be read.",
                                "Write ranges as first-last, like 192.168.1.10-50.");
                    }
                    low[i] = from.isEmpty() ? 0 : Ipv4.octet(from, target);
                    high[i] = to.isEmpty() ? 255 : Ipv4.octet(to, target);
                    if (low[i] > high[i]) {
                        throw new SpecException("\"" + target + "\" runs backwards.",
                                "Put the lower number first: " + high[i] + "-" + low[i] + ".");
                    }
                }
                total *= high[i] - low[i] + 1;
            }
            requireWithinCap(total, target);
            long blocks = (long) (high[0] - low[0] + 1) * (high[1] - low[1] + 1) * (high[2] - low[2] + 1);
            if (blocks > ABSOLUTE_MAX_TARGETS) {
                throw new SpecException("\"" + target + "\" is too broad.", "Use CIDR notation instead.");
            }
            for (int a = low[0]; a <= high[0]; a++) {
                for (int b = low[1]; b <= high[1]; b++) {
                    for (int c = low[2]; c <= high[2]; c++) {
                        long base = ((long) a << 24) | ((long) b << 16) | ((long) c << 8);
                        ranges.add(new IpRange(base | low[3], base | high[3]));
                    }
                }
            }
        }

        private void requireWithinCap(long size, String target) {
            if (!exclusions && size > options.maxTargets()) {
                throw new SpecException(String.format(Locale.ROOT,
                        "\"%s\" expands to %,d addresses; the limit is %,d.", target, size, options.maxTargets()),
                        "Scan a smaller range, or split it into several scans.");
            }
        }

        private static InetAddress parseIpv6(String target) {
            String literal = target;
            if (literal.startsWith("[")) {
                if (!literal.endsWith("]")) {
                    throw new SpecException("\"" + target + "\" has no closing bracket.", "Add the missing ].");
                }
                literal = literal.substring(1, literal.length() - 1);
            }
            if (literal.indexOf('/') >= 0) {
                throw new SpecException("\"" + target + "\" is an IPv6 network.",
                        "IPv6 networks are too large to scan; list single IPv6 addresses.");
            }
            if (literal.indexOf('%') >= 0) {
                throw new SpecException("\"" + target + "\" carries a zone.",
                        "Write the IPv6 address without the part after %.");
            }
            if (literal.indexOf(':') < 0) {
                throw notIpv6(target);
            }
            try {
                return Inet6Address.ofLiteral(literal);
            } catch (IllegalArgumentException e) {
                throw notIpv6(target);
            }
        }

        private static SpecException notIpv6(String target) {
            return new SpecException("\"" + target + "\" is not an IPv6 address.",
                    "Check the address; it has up to eight groups of hexadecimal digits.");
        }

        private static String parseHostName(String target) {
            String name = target.endsWith(".") ? target.substring(0, target.length() - 1) : target;
            if (name.isEmpty() || name.length() > 253) {
                throw notAName(target);
            }
            String[] labels = name.split("\\.", -1);
            for (String label : labels) {
                if (label.isEmpty() || label.length() > 63) {
                    throw notAName(target);
                }
                for (int i = 0; i < label.length(); i++) {
                    char c = label.charAt(i);
                    boolean allowed = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                            || c == '-' || c == '_';
                    if (!allowed) {
                        throw new SpecException("\"" + target + "\" contains \"" + c + "\", which a name cannot have.",
                                "Names use letters, digits, hyphens and dots.");
                    }
                }
                if (label.startsWith("-") || label.endsWith("-")) {
                    throw new SpecException("\"" + target + "\" has a part that starts or ends with a hyphen.",
                            "Remove the hyphen, or check for a mistyped option.");
                }
            }
            if (labels[labels.length - 1].chars().allMatch(c -> c >= '0' && c <= '9')) {
                throw new SpecException("\"" + target + "\" looks like an incomplete address.",
                        "An address has four parts, like 192.168.1.20.");
            }
            return name.toLowerCase(Locale.ROOT);
        }

        private static SpecException notAName(String target) {
            return new SpecException("\"" + abbreviate(target) + "\" is not a valid name.",
                    "Names have parts of 1 to 63 characters separated by dots.");
        }

        private static boolean isNumericForm(String text) {
            return !text.isEmpty()
                    && text.chars().allMatch(c -> (c >= '0' && c <= '9') || c == '.' || c == '-');
        }

        private static int count(String text, char wanted) {
            return (int) text.chars().filter(c -> c == wanted).count();
        }

        private static String abbreviate(String text) {
            return text.length() > 40 ? text.substring(0, 40) + "…" : text;
        }
    }
}
