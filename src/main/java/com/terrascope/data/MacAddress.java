package com.terrascope.data;

import java.util.Locale;

/**
 * Brings a MAC address into the stored form: upper case, colon separated. Null when the text is
 * not a MAC address that can identify a device: not six bytes, all zero, or the broadcast
 * address. A locally administered (randomised) address counts like any other.
 */
final class MacAddress {

    private static final String NOBODY = "00:00:00:00:00:00";
    private static final String EVERYBODY = "FF:FF:FF:FF:FF:FF";

    private MacAddress() {
    }

    static String normalise(String text) {
        if (text == null) {
            return null;
        }
        String digits = text.strip().replace(":", "").replace("-", "").replace(".", "").toUpperCase(Locale.ROOT);
        if (digits.length() != 12 || !digits.chars().allMatch(MacAddress::isHexDigit)) {
            return null;
        }
        StringBuilder mac = new StringBuilder(17);
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) {
                mac.append(':');
            }
            mac.append(digits, i, i + 2);
        }
        String normalised = mac.toString();
        return normalised.equals(NOBODY) || normalised.equals(EVERYBODY) ? null : normalised;
    }

    private static boolean isHexDigit(int c) {
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F');
    }
}
