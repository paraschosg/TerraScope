package com.terrascope.terminal;

import com.terrascope.model.Availability;
import com.terrascope.service.TerminalException;

/** What looking for a shell produced. */
sealed interface ShellSearch {

    /** The shell exists. */
    record Found(Shell shell) implements ShellSearch {
    }

    /**
     * No shell can be started.
     *
     * @param title  short state, e.g. "PowerShell was not found"
     * @param reason one sentence saying where TerraScope looked or what is wrong with the path
     * @param advice one sentence telling the user what to do
     */
    record Missing(String title, String reason, String advice) implements ShellSearch {
    }

    default Availability availability() {
        return switch (this) {
            case Found found -> Availability.ready(found.shell().name());
            case Missing missing -> Availability.missing(missing.title(), missing.reason(), missing.advice());
        };
    }

    /** The shell that was found, or the reason as an exception a screen can show. */
    default Shell shellOrThrow() throws TerminalException {
        return switch (this) {
            case Found found -> found.shell();
            case Missing missing -> throw new TerminalException(
                    missing.title() + ". " + missing.reason(), missing.advice());
        };
    }
}
