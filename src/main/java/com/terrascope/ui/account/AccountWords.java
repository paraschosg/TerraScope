package com.terrascope.ui.account;

import com.terrascope.model.account.UserSettings;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.shell.NavRequest.ShowSettings.Category;

import java.util.OptionalInt;

/** The words and small decisions of Account &amp; Settings, as pure functions. Thread-safe. */
final class AccountWords {

    static final int MIN_PACKETS = 1_000;
    static final int MAX_PACKETS = 5_000_000;
    static final String CONFIRM_WORD = "DELETE";

    /** What is recorded for an account, counted. */
    record Counts(long scans, long devices, long captures) {
    }

    private AccountWords() {
    }

    /** The name of a category in the list and as the pane's title. */
    static String label(Category category) {
        return switch (category) {
            case PROFILE -> "Profile";
            case PASSWORD -> "Password";
            case PRIVACY -> "Privacy & recording";
            case YOUR_DATA -> "Your data";
            case ENGINES -> "Engines";
            case CAPTURE -> "Capture";
            case APPEARANCE -> "Appearance";
            case ABOUT -> "About";
        };
    }

    /** "42 scans, 31 devices, 12 capture summaries and your usage history" (DESIGN §J). */
    static String recorded(Counts counts) {
        return Formats.plural(counts.scans(), "scan", "scans") + ", "
                + Formats.plural(counts.devices(), "device", "devices") + ", "
                + Formats.plural(counts.captures(), "capture summary", "capture summaries")
                + " and your usage history";
    }

    static String deleteDataText(Counts counts) {
        return capitalised(recorded(counts)) + " will be deleted. Your account and its settings stay. "
                + "This cannot be undone.";
    }

    static String deleteAccountText(String username, Counts counts) {
        return "Your account \"" + username + "\" will be deleted with everything recorded for it: "
                + recorded(counts) + ". You will be signed out. This cannot be undone.";
    }

    /** True when the user typed the confirmation word exactly (surrounding spaces ignored). */
    static boolean confirmed(String typed) {
        return typed != null && typed.strip().equals(CONFIRM_WORD);
    }

    /**
     * The packet limit typed by the user: digits, optionally grouped with spaces, narrow spaces,
     * commas or dots. Empty when it is not a number in {@link #MIN_PACKETS}..{@link #MAX_PACKETS}.
     */
    static OptionalInt packetLimit(String typed) {
        if (typed == null) {
            return OptionalInt.empty();
        }
        String digits = typed.replaceAll("[\\s\\u202F\\u00A0,.']", "");
        if (digits.isEmpty() || !digits.chars().allMatch(Character::isDigit) || digits.length() > 9) {
            return OptionalInt.empty();
        }
        int value = Integer.parseInt(digits);
        return value < MIN_PACKETS || value > MAX_PACKETS ? OptionalInt.empty() : OptionalInt.of(value);
    }

    static String packetLimitProblem() {
        return "Enter a number from " + Formats.count(MIN_PACKETS) + " to " + Formats.count(MAX_PACKETS) + ".";
    }

    /** Which recording switches are on, for the status line of the privacy pane. */
    static String recordingSummary(UserSettings settings) {
        StringBuilder out = new StringBuilder();
        append(out, settings.recordScans(), "scans");
        append(out, settings.recordDevices(), "devices");
        append(out, settings.recordCaptureSummaries(), "capture summaries");
        append(out, settings.recordUsage(), "tool usage");
        append(out, settings.recordTerminalCommands(), "terminal commands");
        return out.isEmpty() ? "Nothing is recorded." : "Recording " + out + ".";
    }

    private static void append(StringBuilder out, boolean on, String what) {
        if (on) {
            out.append(out.isEmpty() ? "" : ", ").append(what);
        }
    }

    private static String capitalised(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
