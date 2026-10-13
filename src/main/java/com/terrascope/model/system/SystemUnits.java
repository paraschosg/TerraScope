package com.terrascope.model.system;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * How system facts read, the way Windows shows them: sizes in binary units labelled GB as in
 * Explorer and Task Manager ("15.8 GB", "476 GB", "1.82 TB"), clock speeds in GHz, dates as in the
 * rest of TerraScope. Thread-safe.
 */
public final class SystemUnits {

    private static final String[] BYTES = {"B", "KB", "MB", "GB", "TB", "PB"};
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);

    private SystemUnits() {
    }

    /** 17179869184 → "16 GB"; 511101108224 → "476 GB"; 900 → "900 B". */
    public static String bytes(long bytes) {
        if (bytes < 1024) {
            return Math.max(0, bytes) + " B";
        }
        double value = bytes;
        int unit = 0;
        while (value >= 1024 && unit < BYTES.length - 1) {
            value /= 1024;
            unit++;
        }
        // Three significant digits, the way Explorer rounds: 1.82, 15.8, 476.
        if (value >= 999.5 && unit < BYTES.length - 1) {
            value /= 1024;
            unit++;
        }
        String number = value >= 99.95 ? String.format(Locale.ROOT, "%.0f", value)
                : value >= 9.995 ? String.format(Locale.ROOT, "%.1f", value)
                : String.format(Locale.ROOT, "%.2f", value);
        if (number.contains(".")) {
            number = number.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return number + " " + BYTES[unit];
    }

    /** 3200 → "3.2 GHz"; 800 → "800 MHz". */
    public static String megahertz(long mhz) {
        if (mhz < 1000) {
            return mhz + " MHz";
        }
        String number = String.format(Locale.ROOT, "%.2f", mhz / 1000.0).replaceAll("0+$", "").replaceAll("\\.$", "");
        return number + " GHz";
    }

    /** Link speed in bits per second: 1000000000 → "1 Gbit/s", 866700000 → "867 Mbit/s". */
    public static String bitRate(long bitsPerSecond) {
        String[] units = {"bit/s", "kbit/s", "Mbit/s", "Gbit/s", "Tbit/s"};
        double value = bitsPerSecond;
        int unit = 0;
        while (value >= 1000 && unit < units.length - 1) {
            value /= 1000;
            unit++;
        }
        String number = value >= 9.95 || value == Math.rint(value) ? String.format(Locale.ROOT, "%.0f", value)
                : String.format(Locale.ROOT, "%.1f", value);
        return number + " " + units[unit];
    }

    /** "3 days 4 hours", "5 hours 12 minutes", "12 minutes", "less than a minute". */
    public static String duration(Duration duration) {
        long minutes = duration.toMinutes();
        if (minutes < 1) {
            return "less than a minute";
        }
        long days = minutes / (24 * 60);
        long hours = minutes / 60 % 24;
        long rest = minutes % 60;
        if (days > 0) {
            return plural(days, "day") + (hours > 0 ? " " + plural(hours, "hour") : "");
        }
        if (hours > 0) {
            return plural(hours, "hour") + (rest > 0 ? " " + plural(rest, "minute") : "");
        }
        return plural(rest, "minute");
    }

    /** "30 Sep 2026". */
    public static String date(Instant at, ZoneId zone) {
        return DATE.format(at.atZone(zone));
    }

    /** "30 Sep 2026, 08:41". */
    public static String dateTime(Instant at, ZoneId zone) {
        return DATE_TIME.format(at.atZone(zone));
    }

    /** 0.4612 → "46 %". */
    public static String percent(double fraction) {
        return Math.round(fraction * 100) + " %";
    }

    private static String plural(long value, String noun) {
        return value + " " + noun + (value == 1 ? "" : "s");
    }
}
