package com.terrascope.ui.shell;

/**
 * Window-wide shortcuts of DESIGN §F that a screen carries out. The shell catches the keys and
 * hands the command to the screen that owns it (navigating there first when needed) if that
 * screen implements {@link CommandTarget}.
 */
public enum Command {
    /** Ctrl+Enter: start the scan (Scanner). */
    START_SCAN,
    /** Ctrl+E: start or stop the capture (Capture). */
    TOGGLE_CAPTURE,
    /** Ctrl+/: focus the display filter (Capture). */
    FOCUS_DISPLAY_FILTER,
    /** Ctrl+Shift+P: toggle the screen's side panel (Terminal quick commands). Current screen only. */
    TOGGLE_PANEL,
    /** Esc with no dialog open: close the current screen's drawer or selection. Current screen only. */
    CLOSE
}
