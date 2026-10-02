package com.terrascope.ui.kit;

import com.terrascope.core.Subscription;
import com.terrascope.ui.shell.Dialogs;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * The content of an in-scene dialog ({@code ts-dialog}, DESIGN §E): 480 wide, title in
 * {@code ts-title}, a body, buttons right-aligned with the affirmative rightmost. Shown through
 * {@link Dialogs} so the shell adds the scrim, traps focus and restores it.
 *
 * <pre>
 *   DialogBox box = new DialogBox("Scan a public address?")
 *       .text("203.0.113.10 is on the public internet, not on your local network. ...");
 *   box.cancel("Cancel");
 *   box.confirm("Scan 203.0.113.10", () -&gt; startConfirmed());
 *   box.show(ui.dialogs(), true);
 * </pre>
 *
 * Enter fires the confirm button, Esc the cancel button. Every button closes the dialog after its
 * action. Use on the JavaFX thread.
 */
public final class DialogBox extends VBox {

    private final Label title;
    private final VBox body = new VBox();
    private final HBox buttons = new HBox();
    private Subscription handle;
    private Runnable onClosed;

    public DialogBox(String title) {
        getStyleClass().add("ts-dialog");
        this.title = new Label(title);
        this.title.getStyleClass().add("ts-title");
        this.title.setWrapText(true);
        body.getStyleClass().add("ts-dialog-body");
        buttons.getStyleClass().add("ts-dialog-buttons");
        getChildren().addAll(this.title, body, buttons);
        setAccessibleRole(AccessibleRole.DIALOG);
        setAccessibleText(title);
        setMaxHeight(USE_PREF_SIZE);
        parentProperty().addListener((obs, was, now) -> {
            if (now == null && handle != null) {
                handle = null;
                if (onClosed != null) {
                    onClosed.run();
                }
            }
        });
    }

    /** A paragraph in {@code ts-body}. */
    public DialogBox text(String paragraph) {
        Label label = new Label(paragraph);
        label.getStyleClass().add("ts-body");
        label.setWrapText(true);
        label.setMinHeight(USE_PREF_SIZE);
        body.getChildren().add(label);
        return this;
    }

    /** Any node: a form field, a check box, a banner. */
    public DialogBox content(Node... nodes) {
        body.getChildren().addAll(nodes);
        return this;
    }

    /** The cancel button (secondary, Esc). */
    public Button cancel(String label) {
        return cancel(label, null);
    }

    public Button cancel(String label, Runnable action) {
        Button button = Buttons.secondary(label);
        button.setCancelButton(true);
        return add(button, action);
    }

    /** The affirmative button: primary, rightmost, Enter. */
    public Button confirm(String label, Runnable action) {
        Button button = Buttons.primary(label);
        button.setDefaultButton(true);
        return add(button, action);
    }

    /** The confirm button of a destructive dialog: solid danger, rightmost, never beside a primary. */
    public Button confirmDanger(String label, Runnable action) {
        Button button = Buttons.dangerSolid(label);
        button.setDefaultButton(true);
        return add(button, action);
    }

    /** Another secondary button, left of the ones added later. */
    public Button secondary(String label, Runnable action) {
        return add(Buttons.secondary(label), action);
    }

    /** Called once when the dialog closes, however it closes. */
    public void setOnClosed(Runnable action) {
        onClosed = action;
    }

    /** Shows the dialog; a second call while it shows does nothing and returns the same handle. */
    public Subscription show(Dialogs dialogs, boolean closeOnEscape) {
        if (handle == null) {
            Subscription shown = dialogs.show(this, closeOnEscape);
            handle = () -> {
                shown.close();
                if (handle != null) {
                    handle = null;
                    if (onClosed != null) {
                        onClosed.run();
                    }
                }
            };
        }
        return handle;
    }

    /** Closes the dialog if it is shown. */
    public void close() {
        if (handle != null) {
            handle.close();
        }
    }

    public boolean showing() {
        return handle != null;
    }

    private Button add(Button button, Runnable action) {
        button.setOnAction(e -> {
            if (action != null) {
                action.run();
            }
            close();
        });
        buttons.getChildren().add(button);
        return button;
    }
}
