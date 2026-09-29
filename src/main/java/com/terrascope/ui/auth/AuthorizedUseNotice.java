package com.terrascope.ui.auth;

import com.terrascope.ui.shell.UiContext;

/**
 * The first-run acknowledgement ("Before you scan"). The shell creates it with the session's
 * {@code UiContext} and calls {@link #showIfNeeded()} on the JavaFX thread right after sign-in.
 */
public final class AuthorizedUseNotice {

    public AuthorizedUseNotice(UiContext ui) {
    }

    /**
     * Shows the modal through {@code ui.dialogs()} when the signed-in user has not acknowledged
     * yet, else does nothing. "Continue" records the acknowledgement; "Sign out" signs out.
     */
    public void showIfNeeded() {
    }
}
