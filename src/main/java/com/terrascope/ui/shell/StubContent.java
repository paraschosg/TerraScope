package com.terrascope.ui.shell;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;

/** Stand-in content for a screen that is not built yet. */
public final class StubContent {

    private StubContent() {
    }

    public static Node of(String title) {
        Label label = new Label(title + " is not built yet");
        label.getStyleClass().add("ts-caption");
        StackPane pane = new StackPane(label);
        pane.setAlignment(Pos.CENTER);
        pane.setMinSize(0, 0);
        return pane;
    }
}
