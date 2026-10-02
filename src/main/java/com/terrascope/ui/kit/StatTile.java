package com.terrascope.ui.kit;

import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

import java.util.Locale;

/**
 * One number of a {@link StatStrip}: label ({@code ts-label}, upper case), value ({@code ts-stat})
 * and a delta in words ({@code ts-caption}, never green or red). Live values change at most once a
 * second and are never animated. Use on the JavaFX thread.
 */
public final class StatTile extends VBox {

    private final Label label;
    private final Label value;
    private final Label delta;

    public StatTile(String label, String value, String delta) {
        this.label = new Label(label.toUpperCase(Locale.ROOT));
        this.label.getStyleClass().add("ts-label");
        this.value = new Label(value);
        this.value.getStyleClass().add("ts-stat");
        this.delta = new Label(delta);
        this.delta.getStyleClass().add("ts-caption");
        getChildren().addAll(this.label, this.value, this.delta);
        getStyleClass().add("ts-stat-tile");
        setMinWidth(0);
        updateAccessibleText();
    }

    public void setValue(String text) {
        value.setText(text);
        updateAccessibleText();
    }

    public void setDelta(String text) {
        delta.setText(text);
        updateAccessibleText();
    }

    public String value() {
        return value.getText();
    }

    private void updateAccessibleText() {
        setAccessibleText(label.getText().toLowerCase(Locale.ROOT) + ": " + value.getText() + ", " + delta.getText());
    }
}
