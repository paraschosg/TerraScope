package com.terrascope.ui.shell;

import java.nio.file.Path;

/** What a screen is asked to do when it is navigated to. */
public sealed interface NavRequest {

    /** History and Devices: show this device. Topology: select and focus it. */
    record ShowDevice(String address) implements NavRequest {
    }

    /** History: open this scan. Scanner: show its results. */
    record ShowScan(long scanId) implements NavRequest {
    }

    /** History: open this capture record. */
    record ShowCapture(long captureId) implements NavRequest {
    }

    /** Scanner: prefill the targets; the user still presses Start. */
    record ScanTargets(String targets) implements NavRequest {
    }

    /** Capture: set the display filter so that only this host's traffic is shown. */
    record CaptureHost(String address) implements NavRequest {
    }

    /** Capture: open this file. */
    record OpenCaptureFile(Path file) implements NavRequest {
    }

    /**
     * Terminal: type this command line into the active terminal (opening one when there is none).
     *
     * @param submit false = leave it on the prompt for the user to review and press Enter
     */
    record RunInTerminal(String commandLine, boolean submit) implements NavRequest {
    }

    /**
     * Terminal: open a new tab for this device, titled with the address, showing the notice
     * "Opened from &lt;address&gt;.", and leave {@code commandLine} on the prompt without
     * submitting it.
     *
     * @param commandLine may be blank
     */
    record TerminalForDevice(String address, String commandLine) implements NavRequest {
    }

    /** Account and Settings: open this category. */
    record ShowSettings(Category category) implements NavRequest {

        public enum Category { PROFILE, PASSWORD, PRIVACY, YOUR_DATA, ENGINES, CAPTURE, APPEARANCE, ABOUT }
    }
}
