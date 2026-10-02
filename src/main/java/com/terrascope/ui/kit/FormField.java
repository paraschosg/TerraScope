package com.terrascope.ui.kit;

import javafx.css.PseudoClass;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

import java.util.Locale;

/**
 * A labelled field (DESIGN §E): label above ({@code ts-label}, upper case), the control, and below
 * it either help ({@code ts-caption}), an error (alert-circle, danger, the control turns
 * {@code :invalid} with a 2 px danger border) or a confirmation (check, success, {@code :valid}).
 * Error text says how to fix it: {@code "192.168.1.300" is not an address. Each part must be 0 to 255.}
 * Use on the JavaFX thread.
 */
public final class FormField extends VBox {

    public static final PseudoClass INVALID = PseudoClass.getPseudoClass("invalid");
    public static final PseudoClass VALID = PseudoClass.getPseudoClass("valid");

    private final Label label;
    private final Control control;
    private final Label message = new Label();
    private String help = "";

    public FormField(String label, Control control) {
        this.label = new Label(label.toUpperCase(Locale.ROOT));
        this.label.getStyleClass().add("ts-label");
        this.label.setLabelFor(control);
        this.control = control;
        control.setMaxWidth(Double.MAX_VALUE);
        if (control.getAccessibleText() == null) {
            control.setAccessibleText(label);
        }
        message.getStyleClass().addAll("ts-caption", "ts-field-message");
        message.setMinHeight(Label.USE_PREF_SIZE);
        getChildren().addAll(this.label, control, message);
        getStyleClass().add("ts-form-field");
        showHelpLine();
    }

    public Control control() {
        return control;
    }

    /** Help under the field when there is no error; blank hides the line. */
    public void setHelp(String text) {
        help = text == null ? "" : text;
        if (!control.getPseudoClassStates().contains(INVALID) && !control.getPseudoClassStates().contains(VALID)) {
            showHelpLine();
        }
    }

    public void showError(String text) {
        control.pseudoClassStateChanged(VALID, false);
        control.pseudoClassStateChanged(INVALID, true);
        setMessage(text, Icon.ALERT_CIRCLE, "ts-error");
        control.setAccessibleHelp(text);
    }

    /** E.g. "Valid filter". */
    public void showValid(String text) {
        control.pseudoClassStateChanged(INVALID, false);
        control.pseudoClassStateChanged(VALID, true);
        setMessage(text, Icon.CHECK, "ts-ok");
        control.setAccessibleHelp(text);
    }

    /** Back to the help text. */
    public void clearState() {
        control.pseudoClassStateChanged(INVALID, false);
        control.pseudoClassStateChanged(VALID, false);
        showHelpLine();
    }

    public boolean invalid() {
        return control.getPseudoClassStates().contains(INVALID);
    }

    private void showHelpLine() {
        message.getStyleClass().removeAll("ts-error", "ts-ok");
        message.setGraphic(null);
        message.setText(help);
        message.setManaged(!help.isBlank());
        message.setVisible(!help.isBlank());
        control.setAccessibleHelp(help.isBlank() ? null : help);
    }

    private void setMessage(String text, Icon icon, String styleClass) {
        message.getStyleClass().removeAll("ts-error", "ts-ok");
        message.getStyleClass().add(styleClass);
        message.setGraphic(Icons.of(icon));
        message.setText(text);
        message.setWrapText(true);
        message.setManaged(true);
        message.setVisible(true);
    }
}
