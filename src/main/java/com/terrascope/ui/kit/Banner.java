package com.terrascope.ui.kit;

import javafx.scene.AccessibleRole;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * Inline strip ({@code ts-banner}, DESIGN §E): radius 8, semantic background and border, the tone's
 * icon, a sentence, optionally a title, one action and a close button. For things the user should
 * see in place (driver missing, opened from a device); passing news goes to a toast. Use on the
 * JavaFX thread.
 */
public final class Banner extends HBox {

    private final FontIcon icon;
    private final Label title = new Label();
    private final Label text = new Label();
    private final HBox trailing = new HBox(4);
    private Tone tone;

    public Banner(Tone tone, String text) {
        this(tone, null, text);
    }

    public Banner(Tone tone, String title, String text) {
        getStyleClass().add("ts-banner");
        icon = Icons.of(tone.icon());
        icon.getStyleClass().add("ts-banner-icon");
        this.title.getStyleClass().add("ts-banner-title");
        this.title.setWrapText(true);
        this.text.getStyleClass().add("ts-banner-text");
        this.text.setWrapText(true);
        this.text.setMinHeight(USE_PREF_SIZE);
        this.title.setMinHeight(USE_PREF_SIZE);
        VBox words = new VBox(2, this.title, this.text);
        HBox.setHgrow(words, Priority.ALWAYS);
        words.setMinWidth(0);
        words.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        trailing.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
        getChildren().addAll(icon, words, trailing);
        setAccessibleRole(AccessibleRole.TEXT);
        setTone(tone);
        setTitle(title);
        setText(text);
    }

    public void setTone(Tone tone) {
        if (this.tone != null) {
            getStyleClass().remove(this.tone.styleClass());
        }
        this.tone = tone;
        getStyleClass().add(tone.styleClass());
        icon.setIconLiteral(tone.icon().literal());
    }

    public void setTitle(String value) {
        title.setText(value);
        title.setManaged(value != null && !value.isBlank());
        title.setVisible(title.isManaged());
        updateAccessibleText();
    }

    public void setText(String value) {
        text.setText(value);
        updateAccessibleText();
    }

    /** One compact secondary action at the end. */
    public Button setAction(String label, Runnable action) {
        Button button = Buttons.compact(Buttons.secondary(label));
        button.setOnAction(e -> action.run());
        trailing.getChildren().removeIf(node -> !(node.getProperties().containsKey(Banner.class)));
        trailing.getChildren().addFirst(button);
        return button;
    }

    /** Adds an x that runs {@code onClose} (usually: remove the banner). */
    public Button setClosable(Runnable onClose) {
        Button close = Buttons.compact(Buttons.icon(Icon.X, "Dismiss"));
        close.getProperties().put(Banner.class, Boolean.TRUE);
        close.setOnAction(e -> onClose.run());
        trailing.getChildren().removeIf(node -> node.getProperties().containsKey(Banner.class));
        trailing.getChildren().add(close);
        return close;
    }

    private void updateAccessibleText() {
        String head = title.isManaged() ? title.getText() + ". " : "";
        setAccessibleText(head + text.getText());
    }
}
