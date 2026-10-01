package com.terrascope.fx3d.kit;

import javafx.scene.paint.Color;

/** The three looks of a label over a scene. */
public enum LabelStyle {

    /** Dark text on white. */
    PLAIN(ScenePalette.LABEL_TEXT, ScenePalette.LABEL_FILL),
    /** White on the gateway colour. */
    GATEWAY(ScenePalette.LABEL_TEXT_ON_FILL, ScenePalette.LABEL_FILL_GATEWAY),
    /** White on the accent: the hovered and the selected node. */
    ACCENT(ScenePalette.LABEL_TEXT_ON_FILL, ScenePalette.LABEL_FILL_ACCENT);

    private final Color text;
    private final Color fill;

    LabelStyle(Color text, Color fill) {
        this.text = text;
        this.fill = fill;
    }

    public Color text() {
        return text;
    }

    public Color fill() {
        return fill;
    }
}
