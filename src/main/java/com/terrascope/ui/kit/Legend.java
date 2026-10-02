package com.terrascope.ui.kit;

import com.terrascope.model.capture.ProtocolFamily;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.Locale;

/**
 * Collapsible legend card ({@code ts-legend}, DESIGN §E): 220 wide, rows of 24 px with a glyph or
 * mark, a name and an optional mono value. Every view that encodes data by colour shows one.
 * Use on the JavaFX thread.
 */
public final class Legend extends VBox {

    private final VBox rows = new VBox();
    private final ToggleButton toggle;

    public Legend(String title) {
        getStyleClass().add("ts-legend");
        Label heading = new Label(title.toUpperCase(Locale.ROOT));
        heading.getStyleClass().add("ts-label");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        toggle = new ToggleButton();
        toggle.getStyleClass().addAll("ts-btn-ghost", "ts-icon-only", "ts-compact");
        toggle.setSelected(true);
        toggle.setAccessibleText("Show legend");
        toggle.setGraphic(Icons.of(Icon.CHEVRON_DOWN, 16));
        toggle.setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
        toggle.selectedProperty().addListener((obs, was, open) -> setExpanded(open));
        Tips.install(toggle, "Show or hide the legend");
        HBox header = new HBox(heading, spacer, toggle);
        header.getStyleClass().add("ts-legend-header");
        header.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(header, rows);
        setMaxHeight(Region.USE_PREF_SIZE);
    }

    /** A row with any mark (a {@link Glyph} node, a {@link StateMark}). */
    public Legend add(Node mark, String name, String value) {
        Label nameLabel = new Label(name);
        nameLabel.setMinWidth(0);
        HBox row = new HBox(mark, nameLabel);
        row.getStyleClass().add("ts-legend-row");
        if (value != null && !value.isBlank()) {
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            Label valueLabel = new Label(value);
            valueLabel.getStyleClass().add("ts-legend-value");
            row.getChildren().addAll(spacer, valueLabel);
        }
        rows.getChildren().add(row);
        return this;
    }

    /** A protocol family row: its glyph in its ink and its name. */
    public Legend addFamily(ProtocolFamily family, String value) {
        return add(Glyph.family(family), family.label(), value);
    }

    public void clear() {
        rows.getChildren().clear();
    }

    public void setExpanded(boolean expanded) {
        rows.setManaged(expanded);
        rows.setVisible(expanded);
        toggle.setSelected(expanded);
        toggle.setGraphic(Icons.of(expanded ? Icon.CHEVRON_DOWN : Icon.CHEVRON_RIGHT, 16));
        toggle.setAccessibleText(expanded ? "Hide legend" : "Show legend");
    }

    public boolean expanded() {
        return rows.isManaged();
    }
}
