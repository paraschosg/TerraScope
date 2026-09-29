package com.terrascope.ui.shell;

import com.terrascope.core.AppContext;

/** What every screen receives in its constructor. */
public record UiContext(AppContext app, Navigator navigator, Toasts toasts, Dialogs dialogs) {
}
