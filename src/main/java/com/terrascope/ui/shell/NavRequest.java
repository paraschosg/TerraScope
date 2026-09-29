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
     * Terminal: type this command line into the active terminal.
     *
     * @param submit false = leave it on the prompt for the user to review and press Enter
     */
    record RunInTerminal(String commandLine, boolean submit) implements NavRequest {
    }

    /** Account: scroll to the privacy section. */
    record ShowPrivacy() implements NavRequest {
    }
}
