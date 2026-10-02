package com.terrascope.ui.kit;

import javafx.geometry.Insets;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.Priority;

import java.util.List;

/**
 * One card holding {@link StatTile}s side by side, separated by 1 px rules (DESIGN §E, F2).
 * Tiles share the width equally. Use on the JavaFX thread.
 */
public final class StatStrip extends HBox {

    public StatStrip(StatTile... tiles) {
        getStyleClass().addAll("ts-card", "ts-stat-strip");
        setFillHeight(true);
        setTiles(List.of(tiles));
    }

    public void setTiles(List<StatTile> tiles) {
        getChildren().clear();
        for (int i = 0; i < tiles.size(); i++) {
            StatTile tile = tiles.get(i);
            HBox.setHgrow(tile, Priority.ALWAYS);
            tile.setMaxWidth(Double.MAX_VALUE);
            tile.setPrefWidth(0);
            if (i > 0) {
                Region rule = new Region();
                rule.getStyleClass().add("ts-stat-rule");
                HBox.setMargin(rule, new Insets(16, 0, 16, 0));
                getChildren().add(rule);
            }
            getChildren().add(tile);
        }
    }
}
