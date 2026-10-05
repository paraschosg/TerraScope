package com.terrascope.model.account;

import com.terrascope.model.scan.ScanTiming;

/**
 * Per-account preferences. See docs/ARCHITECTURE.md §5 for what each recording switch covers.
 *
 * @param recordScans             keep scan results in the history
 * @param recordDevices           build the device inventory from scans
 * @param recordCaptureSummaries  keep counts, protocol mix and top talkers of captures (never payloads)
 * @param recordUsage             keep which tool was used, when and for how long
 * @param recordTerminalCommands  keep the text of submitted terminal commands — off by default
 *                                because commands can contain secrets
 * @param reducedMotion           replace 3D idle motion and UI animation with static states
 * @param nmapPath                path of nmap.exe; blank = find it automatically
 * @param defaultTiming           timing preselected in the scanner
 * @param maxPacketsPerCapture    a live capture stops by itself at this many packets
 * @param terminalShell           path of the shell; blank = Windows PowerShell
 * @param terminalFontSize        in points, 9..24
 * @param recordWifi              keep names, signal and security of nearby Wi-Fi networks from
 *                                passive surveys
 * @param recordWebScans          keep web targets reviewed, findings and redacted request/response
 *                                evidence from the passive web review
 */
public record UserSettings(
        boolean recordScans,
        boolean recordDevices,
        boolean recordCaptureSummaries,
        boolean recordUsage,
        boolean recordTerminalCommands,
        boolean reducedMotion,
        String nmapPath,
        ScanTiming defaultTiming,
        int maxPacketsPerCapture,
        String terminalShell,
        int terminalFontSize,
        boolean recordWifi,
        boolean recordWebScans) {

    public static final int DEFAULT_MAX_PACKETS = 1_000_000;

    public UserSettings {
        nmapPath = nmapPath == null ? "" : nmapPath.trim();
        terminalShell = terminalShell == null ? "" : terminalShell.trim();
        defaultTiming = defaultTiming == null ? ScanTiming.POLITE : defaultTiming;
        maxPacketsPerCapture = Math.clamp(maxPacketsPerCapture, 1_000, 5_000_000);
        terminalFontSize = Math.clamp(terminalFontSize, 9, 24);
    }

    /** Without the Wi-Fi and web-review switches, which are then on (their default). */
    public UserSettings(boolean recordScans, boolean recordDevices, boolean recordCaptureSummaries,
                        boolean recordUsage, boolean recordTerminalCommands, boolean reducedMotion, String nmapPath,
                        ScanTiming defaultTiming, int maxPacketsPerCapture, String terminalShell,
                        int terminalFontSize) {
        this(recordScans, recordDevices, recordCaptureSummaries, recordUsage, recordTerminalCommands, reducedMotion,
                nmapPath, defaultTiming, maxPacketsPerCapture, terminalShell, terminalFontSize, true, true);
    }

    /** Without the web-review switch, which is then on (its default). */
    public UserSettings(boolean recordScans, boolean recordDevices, boolean recordCaptureSummaries,
                        boolean recordUsage, boolean recordTerminalCommands, boolean reducedMotion, String nmapPath,
                        ScanTiming defaultTiming, int maxPacketsPerCapture, String terminalShell,
                        int terminalFontSize, boolean recordWifi) {
        this(recordScans, recordDevices, recordCaptureSummaries, recordUsage, recordTerminalCommands, reducedMotion,
                nmapPath, defaultTiming, maxPacketsPerCapture, terminalShell, terminalFontSize, recordWifi, true);
    }

    public static UserSettings defaults() {
        return new UserSettings(true, true, true, true, false, false, "", ScanTiming.POLITE,
                DEFAULT_MAX_PACKETS, "", 13, true, true);
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private boolean recordScans;
        private boolean recordDevices;
        private boolean recordCaptureSummaries;
        private boolean recordUsage;
        private boolean recordTerminalCommands;
        private boolean reducedMotion;
        private String nmapPath;
        private ScanTiming defaultTiming;
        private int maxPacketsPerCapture;
        private String terminalShell;
        private int terminalFontSize;
        private boolean recordWifi;
        private boolean recordWebScans;

        private Builder(UserSettings from) {
            this.recordScans = from.recordScans;
            this.recordDevices = from.recordDevices;
            this.recordCaptureSummaries = from.recordCaptureSummaries;
            this.recordUsage = from.recordUsage;
            this.recordTerminalCommands = from.recordTerminalCommands;
            this.reducedMotion = from.reducedMotion;
            this.nmapPath = from.nmapPath;
            this.defaultTiming = from.defaultTiming;
            this.maxPacketsPerCapture = from.maxPacketsPerCapture;
            this.terminalShell = from.terminalShell;
            this.terminalFontSize = from.terminalFontSize;
            this.recordWifi = from.recordWifi;
            this.recordWebScans = from.recordWebScans;
        }

        public Builder recordScans(boolean value) {
            this.recordScans = value;
            return this;
        }

        public Builder recordDevices(boolean value) {
            this.recordDevices = value;
            return this;
        }

        public Builder recordCaptureSummaries(boolean value) {
            this.recordCaptureSummaries = value;
            return this;
        }

        public Builder recordUsage(boolean value) {
            this.recordUsage = value;
            return this;
        }

        public Builder recordTerminalCommands(boolean value) {
            this.recordTerminalCommands = value;
            return this;
        }

        public Builder reducedMotion(boolean value) {
            this.reducedMotion = value;
            return this;
        }

        public Builder nmapPath(String value) {
            this.nmapPath = value;
            return this;
        }

        public Builder defaultTiming(ScanTiming value) {
            this.defaultTiming = value;
            return this;
        }

        public Builder maxPacketsPerCapture(int value) {
            this.maxPacketsPerCapture = value;
            return this;
        }

        public Builder terminalShell(String value) {
            this.terminalShell = value;
            return this;
        }

        public Builder terminalFontSize(int value) {
            this.terminalFontSize = value;
            return this;
        }

        public Builder recordWifi(boolean value) {
            this.recordWifi = value;
            return this;
        }

        public Builder recordWebScans(boolean value) {
            this.recordWebScans = value;
            return this;
        }

        public UserSettings build() {
            return new UserSettings(recordScans, recordDevices, recordCaptureSummaries, recordUsage,
                    recordTerminalCommands, reducedMotion, nmapPath, defaultTiming, maxPacketsPerCapture,
                    terminalShell, terminalFontSize, recordWifi, recordWebScans);
        }
    }
}
