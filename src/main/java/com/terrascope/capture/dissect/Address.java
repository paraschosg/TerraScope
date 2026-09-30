package com.terrascope.capture.dissect;

import java.util.Locale;
import java.util.Optional;

/**
 * A MAC, IPv4 or IPv6 address as two numbers, with the canonical text used everywhere in
 * TerraScope: dotted IPv4, RFC 5952 IPv6 (lower case, longest run of zero groups compressed) and
 * upper-case colon-separated MAC.
 *
 * @param high the first eight bytes of an IPv6 address; zero for the other kinds
 * @param low  the last eight bytes of an IPv6 address, the 32 bits of an IPv4 address or the 48
 *             bits of a MAC address
 */
public record Address(AddressKind kind, long high, long low) {

    public static Address ipv4(long value) {
        return new Address(AddressKind.IPV4, 0, value & 0xffff_ffffL);
    }

    public static Address ipv6(long high, long low) {
        return new Address(AddressKind.IPV6, high, low);
    }

    public static Address mac(long value) {
        return new Address(AddressKind.MAC, 0, value & 0xffff_ffff_ffffL);
    }

    /** Parses an address in any of the three notations; MAC also with dashes and in lower case. */
    public static Optional<Address> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String trimmed = text.trim();
        Optional<Address> parsed = parseIpv4(trimmed);
        if (parsed.isEmpty()) {
            parsed = parseMac(trimmed);
        }
        if (parsed.isEmpty()) {
            parsed = parseIpv6(trimmed);
        }
        return parsed;
    }

    public static Optional<Address> parseIpv4(String text) {
        long value = ipv4Value(text);
        return value < 0 ? Optional.empty() : Optional.of(ipv4(value));
    }

    public static Optional<Address> parseMac(String text) {
        if (text.length() != 17) {
            return Optional.empty();
        }
        char separator = text.charAt(2);
        if (separator != ':' && separator != '-') {
            return Optional.empty();
        }
        long value = 0;
        for (int i = 0; i < 17; i++) {
            char c = text.charAt(i);
            if (i % 3 == 2) {
                if (c != separator) {
                    return Optional.empty();
                }
            } else {
                int digit = Character.digit(c, 16);
                if (digit < 0) {
                    return Optional.empty();
                }
                value = value << 4 | digit;
            }
        }
        return Optional.of(mac(value));
    }

    public static Optional<Address> parseIpv6(String text) {
        if (text.length() < 2 || text.indexOf(':') < 0) {
            return Optional.empty();
        }
        int gap = text.indexOf("::");
        if (gap >= 0 && text.indexOf("::", gap + 1) >= 0) {
            return Optional.empty();
        }
        int[] head = gap < 0 ? groups(text, true) : groups(text.substring(0, gap), false);
        int[] tail = gap < 0 ? new int[0] : groups(text.substring(gap + 2), true);
        if (head == null || tail == null) {
            return Optional.empty();
        }
        int given = head.length + tail.length;
        if (gap < 0 ? given != 8 : given > 7) {
            return Optional.empty();
        }
        int[] all = new int[8];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(tail, 0, all, 8 - tail.length, tail.length);
        long high = 0;
        long low = 0;
        for (int i = 0; i < 4; i++) {
            high = high << 16 | all[i];
            low = low << 16 | all[i + 4];
        }
        return Optional.of(ipv6(high, low));
    }

    /**
     * The 16-bit groups of a colon-separated run, an IPv4 tail counting as two; null when invalid.
     *
     * @param last true when the run ends the address, the only place a dotted IPv4 tail may stand
     */
    private static int[] groups(String run, boolean last) {
        if (run.isEmpty()) {
            return new int[0];
        }
        String[] parts = run.split(":", -1);
        boolean dotted = parts[parts.length - 1].indexOf('.') >= 0;
        if (dotted && !last) {
            return null;
        }
        int[] result = new int[dotted ? parts.length + 1 : parts.length];
        int plain = dotted ? parts.length - 1 : parts.length;
        for (int i = 0; i < plain; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 4) {
                return null;
            }
            int value = 0;
            for (int k = 0; k < part.length(); k++) {
                int digit = Character.digit(part.charAt(k), 16);
                if (digit < 0) {
                    return null;
                }
                value = value << 4 | digit;
            }
            result[i] = value;
        }
        if (dotted) {
            long embedded = ipv4Value(parts[parts.length - 1]);
            if (embedded < 0) {
                return null;
            }
            result[plain] = (int) (embedded >>> 16);
            result[plain + 1] = (int) (embedded & 0xffff);
        }
        return result;
    }

    /** The 32-bit value of four decimal octets, or -1 when the text is anything else. */
    private static long ipv4Value(String text) {
        long value = 0;
        int octets = 0;
        int position = 0;
        int length = text.length();
        while (position < length) {
            int start = position;
            int octet = 0;
            while (position < length && text.charAt(position) >= '0' && text.charAt(position) <= '9') {
                octet = octet * 10 + (text.charAt(position) - '0');
                position++;
                if (position - start > 3) {
                    return -1;
                }
            }
            if (position == start || octet > 255) {
                return -1;
            }
            value = value << 8 | octet;
            octets++;
            if (position < length) {
                if (text.charAt(position) != '.' || octets == 4 || position == length - 1) {
                    return -1;
                }
                position++;
            }
        }
        return octets == 4 ? value : -1;
    }

    /** Number of bits in an address of this kind. */
    public int bits() {
        return switch (kind) {
            case IPV4 -> 32;
            case IPV6 -> 128;
            case MAC -> 48;
            case NONE -> 0;
        };
    }

    public String text() {
        return text(kind, high, low);
    }

    /** Canonical text of an address given as numbers; empty for {@link AddressKind#NONE}. */
    public static String text(AddressKind kind, long high, long low) {
        return switch (kind) {
            case IPV4 -> ipv4Text(low);
            case IPV6 -> ipv6Text(high, low);
            case MAC -> macText(low);
            case NONE -> "";
        };
    }

    public static String ipv4Text(long value) {
        return (value >>> 24 & 0xff) + "." + (value >>> 16 & 0xff) + "." + (value >>> 8 & 0xff) + "." + (value & 0xff);
    }

    public static String macText(long value) {
        StringBuilder text = new StringBuilder(17);
        for (int shift = 40; shift >= 0; shift -= 8) {
            if (!text.isEmpty()) {
                text.append(':');
            }
            int octet = (int) (value >>> shift & 0xff);
            text.append(Character.forDigit(octet >>> 4, 16)).append(Character.forDigit(octet & 0x0f, 16));
        }
        return text.toString().toUpperCase(Locale.ROOT);
    }

    public static String ipv6Text(long high, long low) {
        int[] groups = new int[8];
        for (int i = 0; i < 4; i++) {
            groups[i] = (int) (high >>> 48 - 16 * i & 0xffff);
            groups[i + 4] = (int) (low >>> 48 - 16 * i & 0xffff);
        }
        boolean mapped = high == 0 && (low >>> 32) == 0xffffL;
        int shown = mapped ? 6 : 8;
        int bestStart = -1;
        int bestLength = 1;
        for (int i = 0; i < shown; ) {
            if (groups[i] != 0) {
                i++;
                continue;
            }
            int start = i;
            while (i < shown && groups[i] == 0) {
                i++;
            }
            if (i - start > bestLength) {
                bestStart = start;
                bestLength = i - start;
            }
        }
        StringBuilder text = new StringBuilder(39);
        for (int i = 0; i < shown; i++) {
            if (i == bestStart) {
                text.append("::");
                i += bestLength - 1;
                continue;
            }
            if (!text.isEmpty() && text.charAt(text.length() - 1) != ':') {
                text.append(':');
            }
            text.append(Integer.toHexString(groups[i]));
        }
        if (mapped) {
            if (text.charAt(text.length() - 1) != ':') {
                text.append(':');
            }
            text.append(ipv4Text(low & 0xffff_ffffL));
        }
        return text.toString();
    }
}
