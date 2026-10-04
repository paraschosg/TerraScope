package com.terrascope.ui.auth;

import com.terrascope.model.account.Session;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.UiContext;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.layout.Region;

import java.util.Objects;
import java.util.Optional;

/**
 * The first-run acknowledgement ("Before you scan"). The shell creates it with the session's
 * {@code UiContext} and calls {@link #showIfNeeded()} on the JavaFX thread right after sign-in.
 *
 * <p>The modal of DESIGN §J, word for word: no Esc, "Continue" stays disabled until the box is
 * ticked and records the acknowledgement off the JavaFX thread; "Sign out" signs out (the app
 * then returns to the sign-in screen).
 */
public final class AuthorizedUseNotice {

    static final String TITLE = "Before you scan";
    static final String PARAGRAPH_1 = "TerraScope sends probes to devices and can read the traffic on a network.";
    static final String PARAGRAPH_2 = "Only use it on networks you own, or where you have clear permission to test. "
            + "Scanning or capturing on someone else's network can be against the law and can disturb the devices on it.";
    static final String CHECK = "I will only scan or capture on networks I own or am authorised to test.";
    static final String PARAGRAPH_3 = "You will be asked again before scanning any address on the public internet.";

    private final UiContext ui;
    private DialogBox box;
    private CheckBox agree;
    private Button continueButton;
    private Button signOutButton;
    private UiWork.Scope work;

    public AuthorizedUseNotice(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
    }

    /**
     * Shows the modal through {@code ui.dialogs()} when the signed-in user has not acknowledged
     * yet, else does nothing. "Continue" records the acknowledgement; "Sign out" signs out.
     */
    public void showIfNeeded() {
        Optional<Session> session = ui.app().accounts().current();
        if (session.isEmpty() || session.get().user().authorizedUseAcknowledged() || showing()) {
            return;
        }
        work = new UiWork.Scope(ui.toasts());
        box = new DialogBox(TITLE).text(PARAGRAPH_1).text(PARAGRAPH_2);
        agree = new CheckBox(CHECK);
        agree.setWrapText(true);
        agree.setMinHeight(Region.USE_PREF_SIZE);
        agree.getStyleClass().add("ts-body");
        box.content(agree);
        box.text(PARAGRAPH_3);
        signOutButton = box.secondary("Sign out", null);
        continueButton = box.confirm("Continue", null);
        continueButton.disableProperty().bind(agree.selectedProperty().not());
        // Both buttons close the dialog only when their work is done.
        continueButton.setOnAction(e -> acknowledge());
        signOutButton.setOnAction(e -> signOut());
        box.setOnClosed(() -> {
            if (work != null) {
                work.close();
            }
        });
        box.show(ui.dialogs(), false);
        agree.requestFocus();
    }

    /** True while the modal is on screen. */
    public boolean showing() {
        return box != null && box.showing();
    }

    private void acknowledge() {
        if (!agree.isSelected()) {
            return;
        }
        setWorking(true);
        work.run(() -> ui.app().accounts().acknowledgeAuthorizedUse(), user -> box.close(), problem -> {
            setWorking(false);
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void signOut() {
        setWorking(true);
        work.run(() -> {
            ui.app().accounts().signOut();
            return Boolean.TRUE;
        }, done -> box.close(), problem -> {
            setWorking(false);
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void setWorking(boolean working) {
        agree.setDisable(working);
        signOutButton.setDisable(working);
        continueButton.disableProperty().unbind();
        if (working) {
            continueButton.setDisable(true);
        } else {
            continueButton.disableProperty().bind(agree.selectedProperty().not());
        }
    }

    // For tests and shots ----------------------------------------------------------------------

    CheckBox checkBox() {
        return agree;
    }

    Button continueButton() {
        return continueButton;
    }

    Button signOutButton() {
        return signOutButton;
    }

    DialogBox dialog() {
        return box;
    }
}
