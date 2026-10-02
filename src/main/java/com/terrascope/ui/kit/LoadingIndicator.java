package com.terrascope.ui.kit;

import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

/**
 * A {@link Spinner} beside words ("Loading devices"). The words are also the accessible text.
 * Create on the JavaFX thread.
 */
public final class LoadingIndicator extends HBox {

    private final Label words;

    public LoadingIndicator(String text) {
        Spinner spinner = new Spinner();
        words = new Label(text);
        getChildren().addAll(spinner, words);
        getStyleClass().add("ts-loading");
        spinner.setAccessibleText(text);
    }

    public void setText(String text) {
        words.setText(text);
    }

    public String getText() {
        return words.getText();
    }
}
