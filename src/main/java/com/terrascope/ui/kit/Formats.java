package com.terrascope.ui.kit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * How numbers, sizes, rates, durations, times and addresses read in TerraScope (DESIGN wireframes):
 * "12 482" (thin grouping), "1.84 M", "12.5 MB", "2.4 Mbit/s", "4 min 12 s", "now", "09:14",
 * "22 Sep", "3 min ago". Units always follow the number after a narrow no-break space so that a
 * value never wraps apart. Pure functions, thread-safe; times take the zone and "now" explicitly.
 */
public final class Formats {

    /** Narrow no-break space: digit grouping and number-unit gap. */
    public static final String THIN = " ";

    private static final Locale EN = Locale.ROOT;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", EN);
    private static final DateTimeFormatter TIME_SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss", EN);
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final String[] COMPACT = {"", " k", " M", " G", " T"};
    private static final String[] BYTES = {"B", "kB", "MB", "GB", "TB"};

    private Formats() {
    }

    // Numbers -------------------------------------------------------------------------------------

    /** 12482 → "12 482" (narrow no-break space every three digits); negative numbers keep their sign. */
    public static String count(long value) {
        String digits = Long.toString(Math.abs(value));
        StringBuilder out = new StringBuilder();
        int lead = digits.length() % 3;
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (i - lead) % 3 == 0) {
                out.append(THIN);
            }
            out.append(digits.charAt(i));
        }
        return (value < 0 ? "-" : "") + out;
    }

    /** Below 10 000 like {@link #count}; above with three significant digits: "12.5 k", "184 k", "1.84 M". */
    public static String compact(long value) {
        if (Math.abs(value) < 10_000) {
            return count(value);
        }
        return scaled(value, 1000, COMPACT).replace(" ", THIN);
    }

    /** "1 device", "12 482 devices". */
    public static String plural(long value, String one, String many) {
        return count(value) + " " + (value == 1 ? one : many);
    }

    /** "142 of 254 addresses". */
    public static String ofTotal(long done, long total, String noun) {
        return count(done) + " of " + count(total) + " " + noun;
    }

    /** 0.4612 → "46 %"; below 1 % but above zero → "<1 %". */
    public static String percent(double fraction) {
        if (fraction > 0 && fraction < 0.005) {
            return "<1" + THIN + "%";
        }
        return Math.round(fraction * 100) + THIN + "%";
    }

    // Sizes and rates -----------------------------------------------------------------------------

    /** Bytes in decimal units, three significant digits: "512 B", "1.5 kB", "12.5 MB", "1.84 GB". */
    public static String bytes(long bytes) {
        if (Math.abs(bytes) < 1000) {
            return bytes + THIN + "B";
        }
        return scaled(bytes, 1000, prefixed(BYTES, " ")).replace(" ", THIN);
    }

    /** "850 bit/s", "12.4 kbit/s", "2.4 Mbit/s". */
    public static String bitRate(double bitsPerSecond) {
        String[] units = {"bit/s", "kbit/s", "Mbit/s", "Gbit/s", "Tbit/s"};
        long value = Math.round(bitsPerSecond);
        if (Math.abs(value) < 1000) {
            return value + THIN + "bit/s";
        }
        return scaled(value, 1000, prefixed(units, " ")).replace(" ", THIN);
    }

    /** "150 packets/s", "12.5 k packets/s". */
    public static String packetRate(double packetsPerSecond) {
        return compact(Math.round(packetsPerSecond)) + " packets/s";
    }

    // Durations -----------------------------------------------------------------------------------

    /** "850 ms", "12 s", "4 min 12 s", "2 min", "1 h 5 min", "3 d 4 h"; negative durations read as 0. */
    public static String duration(Duration duration) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            return "0" + THIN + "s";
        }
        long millis = duration.toMillis();
        if (millis < 1000) {
            return millis + THIN + "ms";
        }
        long seconds = duration.toSeconds();
        if (seconds < 60) {
            return seconds + THIN + "s";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            long rest = seconds % 60;
            return minutes + THIN + "min" + (rest == 0 ? "" : " " + rest + THIN + "s");
        }
        long hours = minutes / 60;
        if (hours < 24) {
            long rest = minutes % 60;
            return hours + THIN + "h" + (rest == 0 ? "" : " " + rest + THIN + "min");
        }
        long days = hours / 24;
        long rest = hours % 24;
        return days + THIN + "d" + (rest == 0 ? "" : " " + rest + THIN + "h");
    }

    /** A rough estimate in words: "less than a minute", "about 2 min", "about 1 h 10 min". */
    public static String estimate(Duration duration) {
        if (duration == null || duration.toSeconds() < 60) {
            return "less than a minute";
        }
        long minutes = Math.round(duration.toSeconds() / 60.0);
        return "about " + duration(Duration.ofMinutes(minutes));
    }

    /** A running clock: "0:07", "12:04", "1:02:03". */
    public static String clock(Duration elapsed) {
        long seconds = Math.max(0, elapsed.toSeconds());
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        return h > 0 ? String.format(EN, "%d:%02d:%02d", h, m, s) : String.format(EN, "%d:%02d", m, s);
    }

    /** Seconds with six decimals, as in the packet list's Time column: "1.204118". */
    public static String seconds(long nanos) {
        return BigDecimal.valueOf(nanos, 9).setScale(6, RoundingMode.HALF_UP).toPlainString();
    }

    // Times ---------------------------------------------------------------------------------------

    /** "08:41". */
    public static String time(Instant at, ZoneId zone) {
        return TIME.format(at.atZone(zone));
    }

    /** "08:41:07". */
    public static String timeSeconds(Instant at, ZoneId zone) {
        return TIME_SECONDS.format(at.atZone(zone));
    }

    /** "30 Sep 2026". */
    public static String date(Instant at, ZoneId zone) {
        return DATE.format(at.atZone(zone));
    }

    /** "30 Sep 2026, 08:41". */
    public static String dateTime(Instant at, ZoneId zone) {
        return date(at, zone) + ", " + time(at, zone);
    }

    /**
     * When something was last seen, as in the device table: "now" (under a minute), "09:14" (today),
     * "22 Sep" (this year), "22 Sep 2025".
     */
    public static String seen(Instant at, Instant now, ZoneId zone) {
        if (Duration.between(at, now).abs().toSeconds() < 60) {
            return "now";
        }
        ZonedDateTime then = at.atZone(zone);
        LocalDate today = now.atZone(zone).toLocalDate();
        if (then.toLocalDate().equals(today)) {
            return TIME.format(then);
        }
        if (then.getYear() == today.getYear()) {
            return DAY_MONTH.format(then);
        }
        return DATE.format(then);
    }

    /**
     * Relative time for activity lists: "just now", "3 min ago", "2 h ago", "yesterday, 18:20",
     * then the date as in {@link #seen}. A time in the future reads as "just now".
     */
    public static String ago(Instant at, Instant now, ZoneId zone) {
        Duration gap = Duration.between(at, now);
        if (gap.toSeconds() < 60) {
            return "just now";
        }
        if (gap.toMinutes() < 60) {
            return gap.toMinutes() + THIN + "min ago";
        }
        LocalDate day = at.atZone(zone).toLocalDate();
        LocalDate today = now.atZone(zone).toLocalDate();
        if (gap.toHours() < 12 || day.equals(today)) {
            return gap.toHours() + THIN + "h ago";
        }
        if (ChronoUnit.DAYS.between(day, today) == 1) {
            return "yesterday, " + time(at, zone);
        }
        return seen(at, now, zone);
    }

    // Addresses -----------------------------------------------------------------------------------

    /** The end of an IPv4 address for narrow lists: "192.168.1.42" → "…1.42"; anything else unchanged. */
    public static String addressTail(String address) {
        String[] parts = address.split("\\.");
        if (parts.length != 4) {
            return address;
        }
        return "…" + parts[2] + "." + parts[3];
    }

    /** "192.168.1.42:443", "[fe80::1]:443". */
    public static String endpoint(String address, int port) {
        return (address.indexOf(':') >= 0 ? "[" + address + "]" : address) + ":" + port;
    }

    /** MAC in upper case with colons: "a4-5e-60-c1-02-9f" → "A4:5E:60:C1:02:9F"; other text unchanged. */
    public static String mac(String mac) {
        String hex = mac.replaceAll("[^0-9A-Fa-f]", "");
        if (hex.length() != 12) {
            return mac;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) {
                out.append(':');
            }
            out.append(hex, i, i + 2);
        }
        return out.toString().toUpperCase(EN);
    }

    // ---------------------------------------------------------------------------------------------

    private static String[] prefixed(String[] units, String gap) {
        String[] out = new String[units.length];
        for (int i = 0; i < units.length; i++) {
            out[i] = gap + units[i];
        }
        return out;
    }

    /** Three significant digits, trailing zeros removed. */
    private static String scaled(long value, double base, String[] units) {
        double v = Math.abs((double) value);
        int unit = 0;
        while (v >= base && unit < units.length - 1) {
            v /= base;
            unit++;
        }
        BigDecimal rounded = new BigDecimal(v).round(new java.math.MathContext(3, RoundingMode.HALF_UP));
        if (rounded.compareTo(BigDecimal.valueOf(base)) >= 0 && unit < units.length - 1) {
            rounded = rounded.divide(BigDecimal.valueOf(base)).round(new java.math.MathContext(3, RoundingMode.HALF_UP));
            unit++;
        }
        String number = rounded.stripTrailingZeros().toPlainString();
        return (value < 0 ? "-" : "") + number + units[unit];
    }
}
