package com.terrascope.ui.kit;

import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.Region;

/**
 * The button variants of DESIGN §E. At most one {@link #primary} per screen; while work runs it
 * turns into a secondary "Stop" ({@link #asStop}). {@link #dangerSolid} only as the confirm button
 * of a destructive dialog. Create on the JavaFX thread.
 */
public final class Buttons {

    private Buttons() {
    }

    public static Button primary(String text) {
        return styled(new Button(text), "ts-btn-primary");
    }

    public static Button secondary(String text) {
        return styled(new Button(text), "ts-btn-secondary");
    }

    public static Button ghost(String text) {
        return styled(new Button(text), "ts-btn-ghost");
    }

    /** Outline danger button with a leading trash icon. */
    public static Button danger(String text) {
        return withIcon(styled(new Button(text), "ts-btn-danger"), Icon.TRASH_2);
    }

    public static Button dangerSolid(String text) {
        return styled(new Button(text), "ts-btn-danger-solid");
    }

    /**
     * A 32 x 32 ghost button showing only an icon; {@code label} becomes its tooltip and
     * accessible text.
     */
    public static Button icon(Icon icon, String label) {
        Button button = styled(new Button(), "ts-btn-ghost");
        iconOnly(button, icon, label);
        return button;
    }

    /** An icon-only ghost toggle (e.g. a drawer or legend toggle). */
    public static ToggleButton iconToggle(Icon icon, String label) {
        ToggleButton button = new ToggleButton();
        button.getStyleClass().add("ts-btn-ghost");
        button.setMinWidth(Region.USE_PREF_SIZE);
        iconOnly(button, icon, label);
        return button;
    }

    /** Adds a leading icon. */
    public static <B extends ButtonBase> B withIcon(B button, Icon icon) {
        button.setGraphic(Icons.of(icon));
        return button;
    }

    /** 28 px tall (toolbars inside panes); 40 px is {@link #large}. */
    public static <B extends ButtonBase> B compact(B button) {
        button.getStyleClass().add("ts-compact");
        return button;
    }

    public static <B extends ButtonBase> B large(B button) {
        button.getStyleClass().add("ts-large");
        return button;
    }

    /**
     * Turns a primary start button into the secondary "Stop" with a square icon while work runs,
     * and back. Keeps the original text and icon for {@code running == false}.
     */
    public static void asStop(Button button, boolean running, String startText, Icon startIcon) {
        button.getStyleClass().removeAll("ts-btn-primary", "ts-btn-secondary");
        if (running) {
            button.getStyleClass().add("ts-btn-secondary");
            button.setText("Stop");
            button.setGraphic(Icons.of(Icon.SQUARE));
        } else {
            button.getStyleClass().add("ts-btn-primary");
            button.setText(startText);
            button.setGraphic(startIcon == null ? null : Icons.of(startIcon));
        }
    }

    private static void iconOnly(ButtonBase button, Icon icon, String label) {
        button.getStyleClass().add("ts-icon-only");
        button.setGraphic(Icons.of(icon));
        button.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        button.setAccessibleText(label);
        Tips.install(button, label);
    }

    private static <B extends ButtonBase> B styled(B button, String styleClass) {
        button.getStyleClass().add(styleClass);
        button.setMnemonicParsing(false);
        button.setMinWidth(Region.USE_PREF_SIZE);
        return button;
    }
}
