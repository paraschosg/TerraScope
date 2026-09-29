package com.terrascope.service;

import com.terrascope.model.Availability;

/**
 * Opens embedded terminals. Publishes {@code TerminalOpened}, {@code TerminalCommand} and
 * {@code TerminalClosed}.
 */
public interface TerminalService {

    Availability availability();

    /** Opens a terminal. Call on the JavaFX thread; returns quickly, the shell starts in the background. */
    TerminalSession open(TerminalOptions options) throws TerminalException;

    /** Disposes every open terminal, e.g. at sign-out. */
    void closeAll();
}
