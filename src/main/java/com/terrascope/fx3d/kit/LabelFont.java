package com.terrascope.fx3d.kit;

import javafx.geometry.Bounds;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The font of every label over a scene, {@code ts-mono} at 11 px, and its measure. Widths are
 * remembered, because the same few hundred texts are measured again whenever the camera moves.
 */
public final class LabelFont implements TextMeasure {

    public static final String FAMILY = "Consolas";
    public static final double SIZE = 11;

    private static final int REMEMBERED_WIDTHS = 1024;

    private final Font font = Font.font(FAMILY, SIZE);
    private final Text ruler = new Text();
    private final double lineHeight;
    private final double ascent;
    private final Map<String, Double> widths = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Double> eldest) {
            return size() > REMEMBERED_WIDTHS;
        }
    };

    public LabelFont() {
        ruler.setFont(font);
        ruler.setText("Mg");
        Bounds bounds = ruler.getLayoutBounds();
        lineHeight = bounds.getHeight();
        ascent = -bounds.getMinY();
    }

    public Font font() {
        return font;
    }

    @Override
    public double width(String text) {
        return widths.computeIfAbsent(text, line -> {
            ruler.setText(line);
            return ruler.getLayoutBounds().getWidth();
        });
    }

    @Override
    public double lineHeight() {
        return lineHeight;
    }

    @Override
    public double ascent() {
        return ascent;
    }
}
