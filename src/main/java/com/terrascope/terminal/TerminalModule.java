package com.terrascope.terminal;

import com.terrascope.core.EventBus;
import com.terrascope.service.SettingsService;
import com.terrascope.service.TerminalService;

/** Embedded terminals. */
public final class TerminalModule implements AutoCloseable {

    private TerminalModule() {
    }

    public static TerminalModule create(EventBus events, SettingsService settings) {
        throw new UnsupportedOperationException("The terminal module is not built yet");
    }

    public TerminalService terminals() {
        throw new UnsupportedOperationException();
    }

    /** Disposes every open terminal and the processes they started. Idempotent. */
    @Override
    public void close() {
    }
}
