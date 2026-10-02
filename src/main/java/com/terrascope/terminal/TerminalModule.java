package com.terrascope.terminal;

import com.jediterm.terminal.DefaultTerminalCopyPasteHandler;
import com.jediterm.terminal.TerminalCopyPasteHandler;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Subscription;
import com.terrascope.service.SettingsService;
import com.terrascope.service.TerminalService;

import java.time.Clock;
import java.util.List;

/**
 * Embedded terminals: PowerShell, or the shell of the settings, behind a Windows pseudo console.
 *
 * <p>Every terminal is disposed when the user signs out and when the module is closed. The font
 * size of the settings is shown in open terminals as soon as the settings change.
 */
public final class TerminalModule implements AutoCloseable {

    private final EmbeddedTerminals terminals;
    private final List<Subscription> subscriptions;

    private TerminalModule(EmbeddedTerminals terminals, List<Subscription> subscriptions) {
        this.terminals = terminals;
        this.subscriptions = subscriptions;
    }

    public static TerminalModule create(EventBus events, SettingsService settings) {
        return create(events, settings, Clock.systemUTC(), ShellLocator.ofThisComputer(),
                new DefaultTerminalCopyPasteHandler());
    }

    /**
     * @param clock     gives the time of the events
     * @param shells    finds the shell of a new terminal
     * @param clipboard where copy puts text and paste takes it from
     */
    static TerminalModule create(EventBus events, SettingsService settings, Clock clock, ShellLocator shells,
                                 TerminalCopyPasteHandler clipboard) {
        EmbeddedTerminals terminals = new EmbeddedTerminals(events, settings, clock, shells, clipboard);
        return new TerminalModule(terminals, List.of(
                events.subscribe(SignedOut.class, signedOut -> terminals.closeAll()),
                events.subscribe(SettingsChanged.class, changed -> terminals.settingsChanged(changed.settings()))));
    }

    public TerminalService terminals() {
        return terminals;
    }

    /**
     * Disposes every open terminal and the processes they started, and waits a few seconds at
     * most until the shells have ended. Idempotent.
     */
    @Override
    public void close() {
        subscriptions.forEach(Subscription::close);
        terminals.close();
    }

    /** The service with what tests need beyond {@link TerminalService}. */
    EmbeddedTerminals embedded() {
        return terminals;
    }
}
