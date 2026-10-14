package com.terrascope.ids.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A rule's port side: {@code any}, a port, a range ({@code 1024:}, {@code :1023}, {@code 80:90}), a
 * variable, a list in brackets, or any of those negated.
 */
public final class PortSet {

    private record Range(int low, int high) {
        boolean contains(int port) {
            return port >= low && port <= high;
        }
    }

    public static final PortSet ANY = new PortSet(true, List.of(), List.of());

    private final boolean any;
    private final List<Range> include;
    private final List<Range> exclude;

    private PortSet(boolean any, List<Range> include, List<Range> exclude) {
        this.any = any;
        this.include = List.copyOf(include);
        this.exclude = List.copyOf(exclude);
    }

    public boolean any() {
        return any && exclude.isEmpty();
    }

    /** @param port -1 for a packet without ports, which matches only {@code any} */
    public boolean matches(int port) {
        if (any()) {
            return true;
        }
        if (port < 0) {
            return false;
        }
        boolean in = any || include.isEmpty();
        for (Range r : include) {
            if (r.contains(port)) {
                in = true;
                break;
            }
        }
        if (!in) {
            return false;
        }
        for (Range r : exclude) {
            if (r.contains(port)) {
                return false;
            }
        }
        return true;
    }

    /** @throws IllegalArgumentException with a reason when it cannot be read */
    public static PortSet parse(String text, Map<String, String> variables) {
        List<Range> include = new ArrayList<>();
        List<Range> exclude = new ArrayList<>();
        boolean[] any = {false};
        add(text.strip(), false, variables, include, exclude, any, 0);
        return new PortSet(any[0], include, exclude);
    }

    private static void add(String text, boolean negated, Map<String, String> variables, List<Range> include,
                            List<Range> exclude, boolean[] any, int depth) {
        if (depth > 16) {
            throw new IllegalArgumentException("port variables refer to each other in a loop");
        }
        String t = text.strip();
        if (t.startsWith("!")) {
            add(t.substring(1), !negated, variables, include, exclude, any, depth + 1);
            return;
        }
        if (t.startsWith("[")) {
            if (!t.endsWith("]")) {
                throw new IllegalArgumentException("unclosed port list " + t);
            }
            for (String part : Lists.split(t.substring(1, t.length() - 1))) {
                add(part, negated, variables, include, exclude, any, depth + 1);
            }
            return;
        }
        if (t.startsWith("$")) {
            String value = variables.get(t.substring(1));
            if (value == null) {
                throw new IllegalArgumentException("unknown port variable " + t);
            }
            add(value, negated, variables, include, exclude, any, depth + 1);
            return;
        }
        if (t.equalsIgnoreCase("any")) {
            if (negated) {
                throw new IllegalArgumentException("!any matches nothing");
            }
            any[0] = true;
            return;
        }
        Range range;
        try {
            int colon = t.indexOf(':');
            if (colon < 0) {
                int port = Integer.parseInt(t);
                range = new Range(port, port);
            } else {
                String low = t.substring(0, colon).strip();
                String high = t.substring(colon + 1).strip();
                range = new Range(low.isEmpty() ? 0 : Integer.parseInt(low), high.isEmpty() ? 65535 : Integer.parseInt(high));
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a port: " + t);
        }
        if (range.low() < 0 || range.high() > 65535 || range.low() > range.high()) {
            throw new IllegalArgumentException("not a port range: " + t);
        }
        (negated ? exclude : include).add(range);
    }
}
