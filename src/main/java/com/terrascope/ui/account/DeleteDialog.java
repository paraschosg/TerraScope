package com.terrascope.ui.account;

import com.terrascope.service.AccountException;
import com.terrascope.ui.auth.PasswordInput;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.UiContext;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;

import java.util.Arrays;

/**
 * The confirmation of "Delete my data…" and "Delete my account…" (DESIGN §J): names what goes,
 * says it cannot be undone, asks for the word DELETE and the password. The solid danger button
 * stays disabled until both are given; it runs the deletion off the JavaFX thread and keeps the
 * dialog open with the reason under the field when the password is wrong. Use on the JavaFX thread.
 */
final class DeleteDialog {

    /** The deletion itself; wipes the password. */
    interface Deletion {
        void delete(char[] password) throws AccountException;
    }

    private final UiContext ui;
    private final UiWork.Scope work;
    private final DialogBox box;
    private final TextField word = new TextField();
    private final FormField wordField = new FormField("Type DELETE to confirm", word);
    private final PasswordInput password = new PasswordInput("Your password", false);
    private final Button confirm;
    private final Button cancel;
    private final String confirmLabel;
    private final Deletion deletion;
    private final Runnable done;
    private boolean busy;

    DeleteDialog(UiContext ui, UiWork.Scope work, String title, String text, String confirmLabel, Deletion deletion,
                 Runnable done) {
        this.ui = ui;
        this.work = work;
        this.confirmLabel = confirmLabel;
        this.deletion = deletion;
        this.done = done;
        word.setPromptText("Type DELETE");
        box = new DialogBox(title).text(text).content(wordField, password.field());
        box.getStylesheets().add(PasswordInput.stylesheet());
        cancel = box.cancel("Cancel");
        confirm = box.confirmDanger(confirmLabel, null);
        confirm.setOnAction(e -> delete());
        word.textProperty().addListener((obs, was, now) -> refresh());
        password.control().textProperty().addListener((obs, was, now) -> {
            password.field().clearState();
            refresh();
        });
        box.setOnClosed(password::clear);
        refresh();
    }

    void show() {
        box.show(ui.dialogs(), true);
        word.requestFocus();
    }

    private void refresh() {
        confirm.setDisable(busy || !AccountWords.confirmed(word.getText()) || password.isEmpty());
    }

    private void delete() {
        if (confirm.isDisabled()) {
            return;
        }
        char[] secret = password.read();
        busy = true;
        refresh();
        confirm.setText("Deleting…");
        cancel.setDisable(true);
        work.run(() -> {
            try {
                deletion.delete(secret);
                return (AccountException) null;
            } catch (AccountException failure) {
                return failure;
            } finally {
                Arrays.fill(secret, '\0');
            }
        }, failure -> {
            busy = false;
            confirm.setText(confirmLabel);
            cancel.setDisable(false);
            if (failure == null) {
                box.close();
                done.run();
            } else if (failure.kind() == AccountException.Kind.WRONG_CREDENTIALS) {
                password.clear();
                password.field().showError(AccountView.words(failure));
                password.requestFocus();
            } else {
                box.close();
                ui.toasts().error(failure);
            }
            refresh();
        }, problem -> {
            busy = false;
            confirm.setText(confirmLabel);
            cancel.setDisable(false);
            refresh();
            UiWork.toast(ui.toasts(), problem);
        });
    }

    // For tests ---------------------------------------------------------------------------------

    TextField wordControl() {
        return word;
    }

    PasswordInput passwordInput() {
        return password;
    }

    Button confirmButton() {
        return confirm;
    }

    DialogBox dialog() {
        return box;
    }
}
