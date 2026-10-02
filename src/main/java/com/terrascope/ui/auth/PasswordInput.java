package com.terrascope.ui.auth;

import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Tips;
import javafx.collections.SetChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.StackPane;

import java.util.Arrays;

/**
 * A password field with a "Show password" eye at its right end, placed in a {@link FormField}
 * (label above, error below). The characters are read as a {@code char[]} without going through a
 * {@code String}; {@link #clear()} empties both the hidden and the revealed field. Use on the
 * JavaFX thread.
 */
public final class PasswordInput {

    private final PasswordField hidden = new PasswordField();
    private final TextField shown = new TextField();
    private final ToggleButton eye = Buttons.iconToggle(Icon.EYE, "Show password");
    private final StackPane box;
    private final FormField field;

    /** @param large 40 px tall (sign-in card) instead of 32 */
    public PasswordInput(String label, boolean large) {
        hidden.getStyleClass().add("ts-password-input");
        shown.getStyleClass().add("ts-password-input");
        if (large) {
            hidden.getStyleClass().add("ts-large");
            shown.getStyleClass().add("ts-large");
        }
        shown.textProperty().bindBidirectional(hidden.textProperty());
        shown.setVisible(false);
        shown.setManaged(false);
        shown.setAccessibleText(label);
        Buttons.compact(eye);
        eye.getStyleClass().add("ts-password-eye");
        eye.setFocusTraversable(true);
        StackPane.setAlignment(eye, Pos.CENTER_RIGHT);
        StackPane.setMargin(eye, new Insets(0, large ? 6 : 2, 0, 0));
        eye.selectedProperty().addListener((obs, was, now) -> reveal(now));
        // The form field takes the masked field as its control (label, accessible text, error
        // state); then the field is moved into the box that also holds the revealed field and the eye.
        field = new FormField(label, hidden);
        box = new StackPane();
        box.setMaxWidth(Double.MAX_VALUE);
        field.getChildren().set(1, box);
        box.getChildren().addAll(hidden, shown, eye);
        hidden.getPseudoClassStates().addListener((SetChangeListener<PseudoClass>) change -> {
            if (change.wasAdded()) {
                shown.pseudoClassStateChanged(change.getElementAdded(), true);
            } else if (change.wasRemoved()) {
                shown.pseudoClassStateChanged(change.getElementRemoved(), false);
            }
        });
    }

    /** The stylesheet of the password field and the strength meter; add it to a parent of either. */
    public static String stylesheet() {
        return java.util.Objects.requireNonNull(PasswordInput.class.getResource("auth.css"), "auth.css")
                .toExternalForm();
    }

    /** Label, field and its message line. */
    public FormField field() {
        return field;
    }

    /** The masked field (listen to its text, give it focus, make Enter submit). */
    public PasswordField control() {
        return hidden;
    }

    /** The field the user currently types in. */
    public TextField activeControl() {
        return eye.isSelected() ? shown : hidden;
    }

    /** A copy of the characters; the caller wipes it (services do so for the arrays they receive). */
    public char[] read() {
        CharSequence text = hidden.getCharacters();
        char[] out = new char[text.length()];
        for (int i = 0; i < out.length; i++) {
            out[i] = text.charAt(i);
        }
        return out;
    }

    public boolean isEmpty() {
        return hidden.getLength() == 0;
    }

    /** Empties the field, hides the characters again and drops any error. */
    public void clear() {
        hidden.clear();
        eye.setSelected(false);
        field.clearState();
    }

    public void requestFocus() {
        activeControl().requestFocus();
    }

    public void setDisable(boolean disable) {
        hidden.setDisable(disable);
        shown.setDisable(disable);
        eye.setDisable(disable);
    }

    /** True when the characters of {@code a} and {@code b} are equal. Does not wipe them. */
    static boolean same(char[] a, char[] b) {
        return Arrays.equals(a, b);
    }

    private void reveal(boolean on) {
        boolean focused = hidden.isFocused() || shown.isFocused();
        int caret = (on ? hidden : shown).getCaretPosition();
        shown.setVisible(on);
        shown.setManaged(on);
        hidden.setVisible(!on);
        hidden.setManaged(!on);
        eye.setGraphic(Icons.of(on ? Icon.EYE_OFF : Icon.EYE));
        String label = on ? "Hide password" : "Show password";
        eye.setAccessibleText(label);
        Tips.install(eye, label);
        if (focused) {
            TextField target = activeControl();
            target.requestFocus();
            target.positionCaret(Math.min(caret, target.getLength()));
        }
    }
}
