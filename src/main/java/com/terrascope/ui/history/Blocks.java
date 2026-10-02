package com.terrascope.ui.history;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.Locale;

/**
 * Building blocks of the detail panels of History and Topology: section headings in
 * {@code ts-label}, label-above-value fields, wrapped sentences and button rows. Create on the
 * JavaFX thread.
 */
public final class Blocks {

    private Blocks() {
    }

    /** A {@code ts-label} heading, upper case, with an optional count ("OPEN PORTS 5"). */
    public static Label heading(String text) {
        Label label = new Label(text.toUpperCase(Locale.ROOT));
        label.getStyleClass().addAll("ts-label", "ts-block-heading");
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    /** A field: label above, value below ({@code ts-mono} when {@code mono}). */
    public static VBox field(String label, String value, boolean mono) {
        Label name = new Label(label.toUpperCase(Locale.ROOT));
        name.getStyleClass().add("ts-label");
        Label text = new Label(value == null || value.isBlank() ? "—" : value);
        text.getStyleClass().add(mono ? "ts-mono" : "ts-body");
        text.setWrapText(true);
        text.setMinHeight(Region.USE_PREF_SIZE);
        VBox box = new VBox(4, name, text);
        box.getStyleClass().add("ts-block-field");
        return box;
    }

    /** Two fields side by side. */
    public static GridPane pair(Node left, Node right) {
        GridPane grid = new GridPane();
        grid.setHgap(16);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(50);
            column.setHgrow(Priority.ALWAYS);
            column.setFillWidth(true);
            grid.getColumnConstraints().add(column);
        }
        grid.add(left, 0, 0);
        grid.add(right, 1, 0);
        GridPane.setValignment(left, javafx.geometry.VPos.TOP);
        GridPane.setValignment(right, javafx.geometry.VPos.TOP);
        return grid;
    }

    /** A wrapped sentence in {@code ts-body} (or {@code ts-caption} when {@code secondary}). */
    public static Label sentence(String text, boolean secondary) {
        Label label = new Label(text);
        label.getStyleClass().add(secondary ? "ts-caption" : "ts-body");
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    /** A line with something on the left and a value on the right (mono). */
    public static HBox line(Node left, String value) {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        spacer.setMinWidth(8);
        HBox row = new HBox(8, left, spacer);
        if (value != null) {
            Label right = new Label(value);
            right.getStyleClass().add("ts-mono");
            right.setMinWidth(Region.USE_PREF_SIZE);
            row.getChildren().add(right);
        }
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("ts-block-line");
        if (left instanceof Label label) {
            label.setMinWidth(0);
        }
        return row;
    }

    /** Buttons that wrap onto further rows when the panel is narrow. */
    public static FlowPane buttons(Button... buttons) {
        FlowPane pane = new FlowPane(8, 8, buttons);
        pane.getStyleClass().add("ts-block-buttons");
        return pane;
    }

    /** A section: heading then content, 8 apart. */
    public static VBox section(String heading, Node... content) {
        VBox box = new VBox(8);
        box.getChildren().add(heading(heading));
        box.getChildren().addAll(content);
        return box;
    }
}
