package com.terrascope.ui.kit;

import javafx.scene.Node;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * Toolbar rows: 48 px, 8 px between controls, padding 8 16, an optional hairline below. Push the
 * rest right with {@link #spacer()}, group with {@link #separator()}. Icon-only buttons come from
 * {@link Buttons#icon}. Use on the JavaFX thread.
 */
public final class Toolbars {

    private Toolbars() {
    }

    public static HBox bar(Node... nodes) {
        HBox bar = new HBox(nodes);
        bar.getStyleClass().add("ts-toolbar");
        return bar;
    }

    /** With a hairline below, for a toolbar that meets a table or pane. */
    public static HBox ruledBar(Node... nodes) {
        HBox bar = bar(nodes);
        bar.getStyleClass().add("ts-hairline-bottom");
        return bar;
    }

    public static Region spacer() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        spacer.setMinWidth(0);
        return spacer;
    }

    /** A 1 x 20 vertical rule. */
    public static Region separator() {
        Region rule = new Region();
        rule.getStyleClass().add("ts-toolbar-separator");
        return rule;
    }

    /** A 1 px horizontal hairline across its parent. */
    public static Region rule() {
        Region rule = new Region();
        rule.getStyleClass().add("ts-rule");
        rule.setMaxWidth(Double.MAX_VALUE);
        return rule;
    }
}
