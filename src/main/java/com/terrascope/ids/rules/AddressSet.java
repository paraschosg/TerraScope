package com.terrascope.ids.rules;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A rule's address side: {@code any}, an address, a CIDR block, a variable, a list in brackets, or
 * any of those negated with {@code !}. An address matches when it is in a positive entry (or there
 * are none) and in no negated entry.
 */
public final class AddressSet {

    /** One network: address bytes and prefix length. */
    private record Network(byte[] bytes, int prefix) {
        boolean contains(byte[] address) {
            if (address.length != bytes.length) {
                return false;
            }
            int full = prefix / 8;
            for (int i = 0; i < full; i++) {
                if (address[i] != bytes[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xFF << (8 - rest)) & 0xFF;
            return (address[full] & mask) == (bytes[full] & mask);
        }
    }

    public static final AddressSet ANY = new AddressSet(true, List.of(), List.of());

    private final boolean any;
    private final List<Network> include;
    private final List<Network> exclude;

    private AddressSet(boolean any, List<Network> include, List<Network> exclude) {
        this.any = any;
        this.include = List.copyOf(include);
        this.exclude = List.copyOf(exclude);
    }

    public boolean any() {
        return any && exclude.isEmpty();
    }

    /** @param address canonical IPv4 or IPv6 text; null (no IP) matches only {@code any} */
    public boolean matches(String address) {
        if (any()) {
            return true;
        }
        return address != null && !address.isEmpty() && matches(bytes(address));
    }

    /** @param bytes the address as 4 or 16 bytes; null (no IP) matches only {@code any} */
    public boolean matches(byte[] bytes) {
        if (any()) {
            return true;
        }
        if (bytes == null) {
            return false;
        }
        boolean in = any || include.isEmpty();
        for (Network n : include) {
            if (n.contains(bytes)) {
                in = true;
                break;
            }
        }
        if (!in) {
            return false;
        }
        for (Network n : exclude) {
            if (n.contains(bytes)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @throws IllegalArgumentException with a reason when it cannot be read
     */
    public static AddressSet parse(String text, Map<String, String> variables) {
        List<Network> include = new ArrayList<>();
        List<Network> exclude = new ArrayList<>();
        boolean[] any = {false};
        add(text.strip(), false, variables, include, exclude, any, 0);
        return new AddressSet(any[0], include, exclude);
    }

    private static void add(String text, boolean negated, Map<String, String> variables, List<Network> include,
                            List<Network> exclude, boolean[] any, int depth) {
        if (depth > 16) {
            throw new IllegalArgumentException("address variables refer to each other in a loop");
        }
        String t = text.strip();
        if (t.startsWith("!")) {
            add(t.substring(1), !negated, variables, include, exclude, any, depth + 1);
            return;
        }
        if (t.startsWith("[")) {
            if (!t.endsWith("]")) {
                throw new IllegalArgumentException("unclosed address list " + t);
            }
            for (String part : Lists.split(t.substring(1, t.length() - 1))) {
                add(part, negated, variables, include, exclude, any, depth + 1);
            }
            return;
        }
        if (t.startsWith("$")) {
            String value = variables.get(t.substring(1));
            if (value == null) {
                throw new IllegalArgumentException("unknown address variable " + t);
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
        Network network = network(t);
        (negated ? exclude : include).add(network);
    }

    private static Network network(String text) {
        String address = text;
        int prefix = -1;
        int slash = text.indexOf('/');
        if (slash >= 0) {
            address = text.substring(0, slash);
            try {
                prefix = Integer.parseInt(text.substring(slash + 1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bad prefix in " + text);
            }
        }
        byte[] bytes = bytes(address);
        if (bytes == null) {
            throw new IllegalArgumentException("not an IP address: " + text);
        }
        int max = bytes.length * 8;
        if (prefix < 0) {
            prefix = max;
        }
        if (prefix > max) {
            throw new IllegalArgumentException("bad prefix in " + text);
        }
        return new Network(bytes, prefix);
    }

    /** Address bytes for literal IPv4/IPv6 text only (never a DNS lookup); null otherwise. */
    static byte[] bytes(String address) {
        String a = address.strip();
        if (a.isEmpty() || !(a.indexOf(':') >= 0 || a.chars().allMatch(c -> Character.isDigit(c) || c == '.'))) {
            return null;
        }
        if (a.indexOf(':') < 0 && a.split("\\.").length != 4) {
            return null;
        }
        try {
            return InetAddress.getByName(a.replaceAll("%.*$", "")).getAddress();
        } catch (UnknownHostException | SecurityException e) {
            return null;
        }
    }
}
