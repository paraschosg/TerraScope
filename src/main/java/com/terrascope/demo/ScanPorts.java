package com.terrascope.demo;

import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.InvalidSpecException.Field;

import java.util.BitSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A validated TCP port specification: single ports, ranges, "top100", "top1000" (any "topN") and
 * "all", separated by commas. Immutable.
 *
 * <p>Positions in the exceptions are 0-based character positions within the trimmed text; the
 * token is the comma-separated part that cannot be used, exactly as typed.
 */
final class ScanPorts {

    private static final Pattern TOP = Pattern.compile("top[ -]?(\\d{1,5})");
    private static final BitSet TOP_100 = ServiceCatalog.top(100);
    private static final BitSet TOP_1000 = ServiceCatalog.top(1000);

    private final String text;
    private final BitSet ports;

    private ScanPorts(String text, BitSet ports) {
        this.text = text;
        this.ports = ports;
    }

    /** @throws InvalidSpecException field PORTS, with the position and the part that cannot be used */
    static ScanPorts parse(String specification) throws InvalidSpecException {
        String text = specification == null ? "" : specification.trim();
        if (text.isEmpty()) {
            throw new InvalidSpecException(Field.PORTS, "No ports are given.",
                    "Type ports like 22,80,443, a range like 1-1024, or top1000.", 0);
        }
        BitSet ports = new BitSet(ServiceCatalog.MAX_PORT + 1);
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
                throw new InvalidSpecException(Field.PORTS, "A port is missing next to a comma.",
                        "Remove the extra comma, or type the port that belongs there.",
                        Math.min(start, text.length() - 1));
            }
            add(ports, text.substring(from, to), from);
            if (comma < 0) {
                break;
            }
            start = comma + 1;
        }
        return new ScanPorts(text, ports);
    }

    /** The specification, trimmed. */
    String text() {
        return text;
    }

    int count() {
        return ports.cardinality();
    }

    boolean contains(int port) {
        return port > 0 && port <= ServiceCatalog.MAX_PORT && ports.get(port);
    }

    /** Whether the specification was one of the "most common ports" forms; drives the nmap arguments. */
    boolean topOnly() {
        return TOP.matcher(text.toLowerCase(Locale.ROOT)).matches();
    }

    /** Ascending ranges in the form nmap's {@code -p} accepts: "22,80,8000-8100". */
    String ranges() {
        StringBuilder out = new StringBuilder();
        int from = ports.nextSetBit(1);
        while (from >= 0) {
            int to = ports.nextClearBit(from) - 1;
            if (!out.isEmpty()) {
                out.append(',');
            }
            out.append(from);
            if (to > from) {
                out.append('-').append(to);
            }
            from = ports.nextSetBit(to + 1);
        }
        return out.toString();
    }

    private static void add(BitSet ports, String token, int position) throws InvalidSpecException {
        String lower = token.toLowerCase(Locale.ROOT);
        if (lower.equals("all")) {
            ports.set(1, ServiceCatalog.MAX_PORT + 1);
            return;
        }
        Matcher top = TOP.matcher(lower);
        if (top.matches()) {
            int count = Integer.parseInt(top.group(1));
            if (count < 1 || count > ServiceCatalog.MAX_PORT) {
                throw problem(token, position, "\"" + token + "\" asks for " + count + " ports. There are 65,535.",
                        "Use top100 or top1000, or all for every port.");
            }
            ports.or(count == 100 ? TOP_100 : count == 1000 ? TOP_1000 : ServiceCatalog.top(count));
            return;
        }
        int dash = token.indexOf('-');
        if (dash < 0) {
            int port = port(token, token, position);
            ports.set(port);
            return;
        }
        String left = token.substring(0, dash).trim();
        String right = token.substring(dash + 1).trim();
        if (left.isEmpty() && right.isEmpty()) {
            throw problem(token, position, "\"" + token + "\" is not a range of ports.",
                    "Write a range like 1-1024.");
        }
        int first = left.isEmpty() ? 1 : port(left, token, position);
        int last = right.isEmpty() ? ServiceCatalog.MAX_PORT : port(right, token, position);
        if (first > last) {
            throw problem(token, position, "\"" + token + "\" runs backwards.", "Put the lower port first.");
        }
        ports.set(first, last + 1);
    }

    private static int port(String text, String token, int position) throws InvalidSpecException {
        boolean digits = !text.isEmpty() && text.chars().allMatch(Character::isDigit);
        if (!digits) {
            throw problem(token, position, "\"" + token + "\" is not a port number.",
                    "Type ports like 22,80,443, a range like 1-1024, or top1000.");
        }
        int value = text.length() > 5 ? Integer.MAX_VALUE : Integer.parseInt(text);
        if (value < 1 || value > ServiceCatalog.MAX_PORT) {
            throw problem(token, position, "\"" + token + "\" is not a port. Ports are 1 to 65535.",
                    "Use a number from 1 to 65535.");
        }
        return value;
    }

    private static InvalidSpecException problem(String token, int position, String message, String advice) {
        return new InvalidSpecException(Field.PORTS, message, advice, position, token);
    }
}
