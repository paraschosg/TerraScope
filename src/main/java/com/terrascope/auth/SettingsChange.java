package com.terrascope.auth;

import com.terrascope.model.account.UserSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Says in words what differs between two versions of an account's settings. */
final class SettingsChange {

    private SettingsChange() {
    }

    /** One phrase per changed setting, separated by commas; empty when nothing changed. */
    static String describe(UserSettings before, UserSettings after) {
        List<String> changes = new ArrayList<>();
        switched(changes, "Recording scans", before.recordScans(), after.recordScans());
        switched(changes, "Recording devices", before.recordDevices(), after.recordDevices());
        switched(changes, "Recording capture summaries", before.recordCaptureSummaries(),
                after.recordCaptureSummaries());
        switched(changes, "Recording tool usage", before.recordUsage(), after.recordUsage());
        switched(changes, "Recording terminal commands", before.recordTerminalCommands(),
                after.recordTerminalCommands());
        switched(changes, "Recording nearby Wi-Fi networks", before.recordWifi(), after.recordWifi());
        switched(changes, "Reduced motion", before.reducedMotion(), after.reducedMotion());
        if (!before.nmapPath().equals(after.nmapPath())) {
            changes.add(after.nmapPath().isEmpty() ? "Nmap is found automatically" : "Nmap path changed");
        }
        if (before.defaultTiming() != after.defaultTiming()) {
            changes.add("Default timing " + after.defaultTiming().label());
        }
        if (before.maxPacketsPerCapture() != after.maxPacketsPerCapture()) {
            changes.add(String.format(Locale.ROOT, "Captures stop at %,d packets", after.maxPacketsPerCapture()));
        }
        if (!before.terminalShell().equals(after.terminalShell())) {
            changes.add(after.terminalShell().isEmpty() ? "Terminal uses Windows PowerShell"
                    : "Terminal shell changed");
        }
        if (before.terminalFontSize() != after.terminalFontSize()) {
            changes.add("Terminal font size " + after.terminalFontSize());
        }
        return String.join(", ", changes);
    }

    private static void switched(List<String> changes, String what, boolean before, boolean after) {
        if (before != after) {
            changes.add(what + (after ? " switched on" : " switched off"));
        }
    }
}
