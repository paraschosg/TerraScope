package com.terrascope.ui.auth;

import com.terrascope.core.AppContext;
import com.terrascope.ui.shell.StubContent;
import javafx.scene.Node;

/**
 * Sign in and create account. Shown by the app while nobody is signed in; it is not a
 * {@code View} because the shell does not exist yet. Success is announced only by the
 * {@code SignedIn} event, which makes the app switch to the shell. Created and used on the
 * JavaFX thread.
 */
public final class SignInView {

    private final Node node = StubContent.of("Sign in");

    public SignInView(AppContext app) {
    }

    /** Fills the window; always the same node. */
    public Node node() {
        return node;
    }

    /** The screen became visible: start the hero, focus the first field. */
    public void onShown() {
    }

    /** The screen was hidden: pause the hero, clear the password fields. */
    public void onHidden() {
    }

    public void dispose() {
    }
}
