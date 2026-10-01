package com.terrascope.scan.spec;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed TCP port specification. Pure logic.
 *
 * <pre>
 *   22,80,443      list                    1-1024    range
 *   -1024          1 to 1024               60000-    60000 to 65535
 *   all, -, *      1 to 65535              top100, top-25, top 1000   the ports most often open
 * </pre>
 * Items combine: "top100,8000-8100,9200".
 */
public final class PortSpec {

    public static final int MIN_PORT = 1;
    public static final int MAX_PORT = 65_535;

    private static final int MAX_SPEC_LENGTH = 32_768;
    private static final Pattern TOP = Pattern.compile("top[-_ ]?(\\d{1,5})");

    private final int[] ports;

    private PortSpec(int[] ports) {
        this.ports = ports;
    }

    /**
     * @param ranking where "topN" takes its ports from; null when no ranking is available
     * @throws SpecException when the specification cannot be used; it names the item and its position
     */
    public static PortSpec parse(String specification, TopPorts ranking) {
        if (specification == null || specification.isBlank()) {
            throw new SpecException("No ports were given.", "Type ports such as 22,80,443, a range, or top100.");
        }
        String text = specification.trim();
        if (text.length() > MAX_SPEC_LENGTH) {
            throw new SpecException("The port list is too long.", "Use ranges such as 1-1024.");
        }
        BitSet chosen = new BitSet(MAX_PORT + 1);
        int itemStart = 0;
        while (itemStart <= text.length()) {
            int comma = text.indexOf(',', itemStart);
            int itemEnd = comma < 0 ? text.length() : comma;
            String raw = text.substring(itemStart, itemEnd);
            String item = raw.trim();
            int position = itemStart + (raw.length() - raw.stripLeading().length());
            if (item.isEmpty()) {
                throw new SpecException("The port list has an empty item.", "Remove the extra comma.", null,
                        Math.min(itemStart, text.length() - 1));
            }
            try {
                addItem(item, ranking, chosen);
            } catch (SpecException e) {
                throw e.at(item, position);
            }
            itemStart = itemEnd + 1;
        }
        return new PortSpec(chosen.stream().toArray());
    }

    private static void addItem(String item, TopPorts ranking, BitSet chosen) {
        String lower = item.toLowerCase(Locale.ROOT);
        if (lower.equals("all") || lower.equals("-") || lower.equals("*")) {
            chosen.set(MIN_PORT, MAX_PORT + 1);
            return;
        }
        Matcher top = TOP.matcher(lower);
        if (top.matches()) {
            addTopPorts(item, Integer.parseInt(top.group(1)), ranking, chosen);
            return;
        }
        if (lower.startsWith("t:") || lower.startsWith("u:") || lower.startsWith("s:")) {
            throw new SpecException("\"" + item + "\" names a protocol.",
                    "Leave out the prefix; ports here are TCP ports.");
        }
        int dash = item.indexOf('-');
        if (dash < 0) {
            chosen.set(number(item, item));
            return;
        }
        if (item.indexOf('-', dash + 1) >= 0) {
            throw new SpecException("\"" + item + "\" is not a port range.", "Write ranges as first-last, like 8000-8100.");
        }
        String from = item.substring(0, dash).trim();
        String to = item.substring(dash + 1).trim();
        int low = from.isEmpty() ? MIN_PORT : number(from, item);
        int high = to.isEmpty() ? MAX_PORT : number(to, item);
        if (low > high) {
            throw new SpecException("\"" + item + "\" runs backwards.", "Put the lower port first.");
        }
        chosen.set(low, high + 1);
    }

    private static void addTopPorts(String item, int count, TopPorts ranking, BitSet chosen) {
        if (count < 1 || count > MAX_PORT) {
            throw new SpecException("\"" + item + "\" asks for an impossible number of ports.",
                    "Choose a number from 1 to " + MAX_PORT + ".");
        }
        int[] top = ranking == null ? new int[0] : ranking.topTcp(count);
        if (top.length == 0) {
            throw new SpecException("\"" + item + "\" cannot be used: no port frequency table is available.",
                    "List the ports or give a range.");
        }
        for (int port : top) {
            chosen.set(checked(port, item));
        }
    }

    private static int number(String text, String item) {
        boolean digitsOnly = !text.isEmpty() && text.length() <= 5 && text.chars().allMatch(c -> c >= '0' && c <= '9');
        if (!digitsOnly) {
            throw new SpecException("\"" + item + "\" is not a port.",
                    "Ports are numbers from " + MIN_PORT + " to " + MAX_PORT + ".");
        }
        return checked(Integer.parseInt(text), item);
    }

    private static int checked(int port, String item) {
        if (port < MIN_PORT || port > MAX_PORT) {
            throw new SpecException("\"" + item + "\" is not a port: " + port + " is out of range.",
                    "Ports are numbers from " + MIN_PORT + " to " + MAX_PORT + ".");
        }
        return port;
    }

    /** Ascending, distinct. The array is a copy. */
    public int[] ports() {
        return ports.clone();
    }

    public int size() {
        return ports.length;
    }

    public boolean contains(int port) {
        return Arrays.binarySearch(ports, port) >= 0;
    }

    /** Compact form that is also valid as the value of nmap's {@code -p}: "22,80,443,8000-8100". */
    public String canonical() {
        StringBuilder text = new StringBuilder();
        int i = 0;
        while (i < ports.length) {
            int last = i;
            while (last + 1 < ports.length && ports[last + 1] == ports[last] + 1) {
                last++;
            }
            if (!text.isEmpty()) {
                text.append(',');
            }
            text.append(ports[i]);
            if (last > i) {
                text.append('-').append(ports[last]);
            }
            i = last + 1;
        }
        return text.toString();
    }

    @Override
    public String toString() {
        return canonical();
    }
}
