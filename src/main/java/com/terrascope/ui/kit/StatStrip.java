package com.terrascope.ui.kit;

import javafx.scene.layout.HBox;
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
        getChildren().setAll(tiles);
        for (int i = 0; i < tiles.size(); i++) {
            StatTile tile = tiles.get(i);
            HBox.setHgrow(tile, Priority.ALWAYS);
            tile.setMaxWidth(Double.MAX_VALUE);
            tile.setPrefWidth(0);
            tile.getStyleClass().remove("ts-ruled");
            if (i > 0) {
                tile.getStyleClass().add("ts-ruled");
            }
        }
    }
}
