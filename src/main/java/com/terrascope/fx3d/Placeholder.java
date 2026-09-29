package com.terrascope.fx3d;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;

/** Stand-in content until a scene is implemented. */
final class Placeholder {

    private Placeholder() {
    }

    static Node of(String name) {
        Label label = new Label(name);
        label.getStyleClass().add("ts-caption");
        StackPane pane = new StackPane(label);
        pane.setAlignment(Pos.CENTER);
        pane.setMinSize(0, 0);
        return pane;
    }
}
