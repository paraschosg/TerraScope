package com.terrascope.demo;

import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.InvalidSpecException.Field;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * A validated target specification: single addresses, CIDR blocks, ranges, IPv6 literals and host
 * names, separated by commas. Parsing sends nothing; host names are looked up through the function
 * handed to {@link #parse}. Immutable.
 *
 * <p>Positions in the exceptions are 0-based character positions within the trimmed text; the
 * token is the comma-separated part that cannot be used, exactly as typed.
 */
final class ScanTargets {

    /** The hard cap on addresses one scan may cover. */
    static final long MAX_ADDRESSES = 65_536;

    /** Inclusive range of IPv4 addresses. */
    record Range(long first, long last) {
        long size() {
            return last - first + 1;
        }

        boolean contains(long address) {
            return address >= first && address <= last;
        }
    }

    private record Part(String token, List<Range> ranges, String ipv6, String name, String nameAddress) {
    }

    private static final long[][] LOCAL_BLOCKS = {
            {Ipv4.parse("10.0.0.0"), Ipv4.parse("10.255.255.255")},
            {Ipv4.parse("172.16.0.0"), Ipv4.parse("172.31.255.255")},
            {Ipv4.parse("192.168.0.0"), Ipv4.parse("192.168.255.255")},
            {Ipv4.parse("127.0.0.0"), Ipv4.parse("127.255.255.255")},
            {Ipv4.parse("169.254.0.0"), Ipv4.parse("169.254.255.255")},
    };

    private final String text;
    private final List<Part> parts;
    private final List<Range> ranges;
    private final List<String> ipv6;
    private final Map<String, String> names;
    private final long count;

    private ScanTargets(String text, List<Part> parts) {
        this.text = text;
        this.parts = List.copyOf(parts);
        List<Range> all = new ArrayList<>();
        Set<String> literals = new LinkedHashSet<>();
        Map<String, String> resolved = new LinkedHashMap<>();
        for (Part part : parts) {
            all.addAll(part.ranges());
            if (part.ipv6() != null) {
                literals.add(part.ipv6());
            }
            if (part.name() != null) {
                resolved.put(part.name(), part.nameAddress());
            }
        }
        for (String address : resolved.values()) {
            long value = Ipv4.tryParse(address);
            if (value >= 0) {
                all.add(new Range(value, value));
            } else {
                literals.add(address);
            }
        }
        this.ranges = merge(all);
        this.ipv6 = List.copyOf(literals);
        this.names = java.util.Collections.unmodifiableMap(resolved);
        long total = literals.size();
        for (Range range : ranges) {
            total += range.size();
        }
        this.count = total;
    }

    /**
     * @param targets as typed; surrounding blanks are ignored
     * @param lookup  address of a host name (IPv4 or IPv6 text), or empty when the name has no answer
     * @throws InvalidSpecException field TARGETS, with the position and the part that cannot be used
     */
    static ScanTargets parse(String targets, Function<String, Optional<String>> lookup) throws InvalidSpecException {
        String text = targets == null ? "" : targets.trim();
        if (text.isEmpty()) {
            throw new InvalidSpecException(Field.TARGETS, "No target is given.",
                    "Type an address, a range or a network, for example 192.168.1.0/24.", 0);
        }
        List<Part> parts = new ArrayList<>();
        int start = 0;
        while (start <= text.length()) {
            int comma = text.indexOf(',', start);
            int end = comma < 0 ? text.length() : comma;
            int from = start;
            int to = end;
            while (from < to && Character.isWhitespace(text.charAt(from))) {
                from++;
            }
            while (to > from && Character.isWhitespace(text.charAt(to - 1))) {
                to--;
            }
            if (from == to) {
                throw new InvalidSpecException(Field.TARGETS, "A target is missing next to a comma.",
                        "Remove the extra comma, or type the target that belongs there.", Math.min(start, text.length() - 1));
            }
            parts.add(parsePart(text.substring(from, to), from, lookup));
            if (comma < 0) {
                break;
            }
            start = comma + 1;
        }
        ScanTargets result = new ScanTargets(text, parts);
        if (result.count > MAX_ADDRESSES) {
            throw new InvalidSpecException(Field.TARGETS,
                    String.format(Locale.ROOT, "The targets cover %,d addresses. One scan can cover at most %,d.",
                            result.count, MAX_ADDRESSES),
                    "Scan a smaller part of the network at a time.", 0);
        }
        return result;
    }

    /** The specification, trimmed. */
    String text() {
        return text;
    }

    /** Addresses the targets expand to; overlapping parts count once. */
    long count() {
        return count;
    }

    /** Merged IPv4 ranges, ascending. */
    List<Range> ranges() {
        return ranges;
    }

    /** IPv6 addresses in canonical text, including those host names resolved to. */
    List<String> ipv6Addresses() {
        return ipv6;
    }

    /** Host names (lower case) and the address each resolved to. */
    Map<String, String> names() {
        return names;
    }

    boolean hasIpv6() {
        return !ipv6.isEmpty();
    }

    /** Whether the targets include this address (IPv4 or IPv6 text). */
    boolean covers(String address) {
        return indexOf(address) >= 0;
    }

    /**
     * 0-based position of the address in the order a scan walks the targets (IPv4 ascending, then
     * IPv6), or -1 when the targets do not include it.
     */
    long indexOf(String address) {
        long value = Ipv4.tryParse(address);
        if (value >= 0) {
            long before = 0;
            for (Range range : ranges) {
                if (range.contains(value)) {
                    return before + (value - range.first());
                }
                before += range.size();
            }
            return -1;
        }
        String canonical = Ipv6.canonical(address);
        int index = canonical == null ? -1 : ipv6.indexOf(canonical);
        return index < 0 ? -1 : count - ipv6.size() + index;
    }

    /** The parts, as typed, that reach outside private, loopback and link-local address space. */
    List<String> publicTargets() {
        List<String> found = new ArrayList<>();
        for (Part part : parts) {
            boolean open = false;
            for (Range range : part.ranges()) {
                open |= !withinLocalBlock(range);
            }
            if (part.ipv6() != null) {
                open |= Ipv6.isPublic(part.ipv6());
            }
            if (part.nameAddress() != null) {
                open |= Ipv4.isAddress(part.nameAddress())
                        ? Ipv4.isPublic(Ipv4.parse(part.nameAddress()))
                        : Ipv6.isPublic(part.nameAddress());
            }
            if (open && !found.contains(part.token())) {
                found.add(part.token());
            }
        }
        return found;
    }

    /** The parts as typed, one list element each, in the form nmap accepts. */
    List<String> tokens() {
        return parts.stream().map(Part::token).toList();
    }

    /**
     * The parts of a specification, trimmed and lower-cased, as a set: two specifications with the
     * same set are the same for {@code HistoryService.previousOf}.
     */
    static Set<String> normalized(String specification) {
        Set<String> parts = new LinkedHashSet<>();
        for (String part : (specification == null ? "" : specification).split(",")) {
            String trimmed = part.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                parts.add(trimmed);
            }
        }
        return parts;
    }

    // Parsing ----------------------------------------------------------------------------------

    private static Part parsePart(String token, int position, Function<String, Optional<String>> lookup)
            throws InvalidSpecException {
        for (int i = 0; i < token.length(); i++) {
            if (Character.isWhitespace(token.charAt(i))) {
                throw problem(token, position, "\"" + token + "\" contains a space.",
                        "Separate targets with commas, for example 192.168.1.10, 192.168.1.20.");
            }
        }
        if (token.indexOf(':') >= 0 || token.startsWith("[")) {
            return ipv6Part(token, position);
        }
        if (token.indexOf('/') >= 0) {
            return new Part(token, List.of(cidr(token, position)), null, null, null);
        }
        if (numericForm(token)) {
            return new Part(token, numeric(token, position), null, null, null);
        }
        return namePart(token, position, lookup);
    }

    private static Part ipv6Part(String token, int position) throws InvalidSpecException {
        if (token.indexOf('/') >= 0) {
            throw problem(token, position, "\"" + token + "\" is an IPv6 network. IPv6 networks are too large to scan.",
                    "Give single IPv6 addresses instead.");
        }
        String canonical = Ipv6.canonical(token);
        if (canonical == null) {
            throw problem(token, position, "\"" + token + "\" is not an IPv6 address.",
                    "An IPv6 address looks like fd3a:6c1f:9b2e::1.");
        }
        return new Part(token, List.of(), canonical, null, null);
    }

    private static Range cidr(String token, int position) throws InvalidSpecException {
        int slash = token.indexOf('/');
        String addressText = token.substring(0, slash);
        String prefixText = token.substring(slash + 1);
        long address = address(addressText, token, position);
        int prefix = -1;
        if (!prefixText.isEmpty() && prefixText.length() <= 2 && prefixText.chars().allMatch(Character::isDigit)) {
            prefix = Integer.parseInt(prefixText);
        }
        if (prefix < 0 || prefix > 32) {
            throw problem(token, position, "\"" + token + "\" is not a network. The part after the slash must be 0 to 32.",
                    "A home network is usually written like 192.168.1.0/24.");
        }
        long first = Ipv4.network(address, prefix);
        long last = Ipv4.broadcast(address, prefix);
        if (prefix <= 30) {
            first++;
            last--;
        }
        checkSize(last - first + 1, token, position);
        return new Range(first, last);
    }

    private static List<Range> numeric(String token, int position) throws InvalidSpecException {
        int dash = token.indexOf('-');
        if (dash < 0) {
            long address = address(token, token, position);
            return List.of(new Range(address, address));
        }
        String left = token.substring(0, dash);
        String right = token.substring(dash + 1);
        if (dots(left) == 3 && dots(right) == 3 && right.indexOf('-') < 0) {
            long first = address(left, token, position);
            long last = address(right, token, position);
            if (first > last) {
                throw backwards(token, position);
            }
            checkSize(last - first + 1, token, position);
            return List.of(new Range(first, last));
        }
        String[] octets = token.split("\\.", -1);
        if (octets.length != 4) {
            throw notAnAddress(token, position);
        }
        int[] low = new int[4];
        int[] high = new int[4];
        long size = 1;
        for (int i = 0; i < 4; i++) {
            String octet = octets[i];
            int split = octet.indexOf('-');
            if (split < 0) {
                low[i] = octet(octet, token, position);
                high[i] = low[i];
            } else {
                String from = octet.substring(0, split);
                String to = octet.substring(split + 1);
                if (from.isEmpty() || to.isEmpty() || to.indexOf('-') >= 0) {
                    throw problem(token, position, "\"" + token + "\" is not a range.",
                            "Write a range like 192.168.1.10-50 or 192.168.1.10-192.168.1.50.");
                }
                low[i] = octet(from, token, position);
                high[i] = octet(to, token, position);
                if (low[i] > high[i]) {
                    throw backwards(token, position);
                }
            }
            size *= high[i] - low[i] + 1;
        }
        checkSize(size, token, position);
        List<Range> ranges = new ArrayList<>();
        for (int a = low[0]; a <= high[0]; a++) {
            for (int b = low[1]; b <= high[1]; b++) {
                for (int c = low[2]; c <= high[2]; c++) {
                    long base = ((long) a << 24) | ((long) b << 16) | ((long) c << 8);
                    ranges.add(new Range(base | low[3], base | high[3]));
                }
            }
        }
        return ranges;
    }

    private static Part namePart(String token, int position, Function<String, Optional<String>> lookup)
            throws InvalidSpecException {
        String name = token.endsWith(".") ? token.substring(0, token.length() - 1) : token;
        boolean valid = !name.isEmpty() && name.length() <= 253;
        for (String label : name.split("\\.", -1)) {
            valid &= !label.isEmpty() && label.length() <= 63 && !label.startsWith("-") && !label.endsWith("-");
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                valid &= (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-'
                        || c == '_';
            }
        }
        if (!valid) {
            throw problem(token, position, "\"" + token + "\" is not an address or a name.",
                    "Use an address like 192.168.1.20, a network like 192.168.1.0/24, or a name like printer.lan.");
        }
        String lower = name.toLowerCase(Locale.ROOT);
        Optional<String> address = lookup.apply(lower);
        if (address.isEmpty()) {
            throw problem(token, position, "\"" + token + "\" could not be found.",
                    "Check the spelling, or use the device's address instead.");
        }
        return new Part(token, List.of(), null, lower, address.get());
    }

    private static long address(String text, String token, int position) throws InvalidSpecException {
        if (dots(text) != 3) {
            throw notAnAddress(token, position);
        }
        long value = 0;
        for (String octet : text.split("\\.", -1)) {
            value = (value << 8) | octet(octet, token, position);
        }
        return value;
    }

    private static int octet(String text, String token, int position) throws InvalidSpecException {
        if (text.isEmpty() || text.length() > 3 || !text.chars().allMatch(Character::isDigit)
                || Integer.parseInt(text) > 255) {
            throw problem(token, position, "\"" + token + "\" is not an address. Each part must be 0 to 255.",
                    "An address has four parts, like 192.168.1.20.");
        }
        return Integer.parseInt(text);
    }

    private static void checkSize(long size, String token, int position) throws InvalidSpecException {
        if (size > MAX_ADDRESSES) {
            throw problem(token, position,
                    String.format(Locale.ROOT, "\"%s\" covers %,d addresses. One scan can cover at most %,d.",
                            token, size, MAX_ADDRESSES),
                    "Scan a smaller part of the network at a time.");
        }
    }

    private static InvalidSpecException notAnAddress(String token, int position) {
        return problem(token, position, "\"" + token + "\" is not an address.",
                "An address has four parts, like 192.168.1.20.");
    }

    private static InvalidSpecException backwards(String token, int position) {
        return problem(token, position, "\"" + token + "\" runs backwards.", "Put the lower address first.");
    }

    private static InvalidSpecException problem(String token, int position, String message, String advice) {
        return new InvalidSpecException(Field.TARGETS, message, advice, position, token);
    }

    private static boolean numericForm(String token) {
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (!((c >= '0' && c <= '9') || c == '.' || c == '-')) {
                return false;
            }
        }
        return true;
    }

    private static int dots(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '.') {
                count++;
            }
        }
        return count;
    }

    private static boolean withinLocalBlock(Range range) {
        for (long[] block : LOCAL_BLOCKS) {
            if (range.first() >= block[0] && range.last() <= block[1]) {
                return true;
            }
        }
        return false;
    }

    private static List<Range> merge(List<Range> ranges) {
        List<Range> sorted = new ArrayList<>(ranges);
        sorted.sort(Comparator.comparingLong(Range::first));
        List<Range> merged = new ArrayList<>();
        for (Range range : sorted) {
            if (!merged.isEmpty() && range.first() <= merged.getLast().last() + 1) {
                Range last = merged.removeLast();
                merged.add(new Range(last.first(), Math.max(last.last(), range.last())));
            } else {
                merged.add(range);
            }
        }
        return List.copyOf(merged);
    }
}
