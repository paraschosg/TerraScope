package com.terrascope.ui.shell;

import com.terrascope.core.AppContext;

import java.time.Clock;
import java.util.Objects;

/**
 * What every screen receives in its constructor.
 *
 * @param clock the shell's clock: read "now" and the time zone from it for every relative or
 *              absolute time a screen shows ("3 min ago", "seen now", "2 Oct, 14:05"). The system
 *              clock in the app; sample time in demo shots and tests
 */
public record UiContext(AppContext app, Navigator navigator, Toasts toasts, Dialogs dialogs, Clock clock) {

    public UiContext {
        Objects.requireNonNull(app, "app");
        Objects.requireNonNull(navigator, "navigator");
        Objects.requireNonNull(toasts, "toasts");
        Objects.requireNonNull(dialogs, "dialogs");
        Objects.requireNonNull(clock, "clock");
    }

    /** The same context over other services (e.g. a shot that swaps one service). */
    public UiContext withApp(AppContext other) {
        return new UiContext(other, navigator, toasts, dialogs, clock);
    }
}
