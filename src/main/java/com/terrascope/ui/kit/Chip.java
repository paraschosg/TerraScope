package com.terrascope.ui.kit;

import javafx.scene.control.Label;
import javafx.scene.layout.Region;

import java.util.Locale;

/**
 * Status chip ({@code ts-chip}, DESIGN §E): 20 px pill with a leading 8 px mark and the word in the
 * semantic ink. Table chip ({@link #table}): 18 px, radius 2, no border. Use on the JavaFX thread.
 */
public final class Chip extends Label {

    public enum Variant {
        SUCCESS(Glyph.DISC), WARNING(Glyph.HALF_DISC), DANGER(Glyph.TRIANGLE), INFO(Glyph.DISC),
        NEUTRAL(Glyph.RING), NEW(Glyph.DIAMOND);

        private final Glyph mark;

        Variant(Glyph mark) {
            this.mark = mark;
        }

        public Glyph mark() {
            return mark;
        }

        String styleClass() {
            return "ts-chip-" + name().toLowerCase(Locale.ROOT);
        }
    }

    private Variant variant;

    public Chip(Variant variant, String text) {
        this(variant, variant.mark, text);
    }

    /** With another mark than the variant's default. */
    public Chip(Variant variant, Glyph mark, String text) {
        super(text);
        getStyleClass().add("ts-chip");
        setMinWidth(Region.USE_PREF_SIZE);
        setVariant(variant, mark);
    }

    /** The compact chip for table cells. */
    public static Chip table(Variant variant, String text) {
        Chip chip = new Chip(variant, text);
        chip.getStyleClass().add("ts-chip-table");
        return chip;
    }

    public void setVariant(Variant variant) {
        setVariant(variant, variant.mark);
    }

    public void setVariant(Variant variant, Glyph mark) {
        if (this.variant != null) {
            getStyleClass().remove(this.variant.styleClass());
        }
        this.variant = variant;
        getStyleClass().add(variant.styleClass());
        setGraphic(mark.mark());
    }

    public Variant variant() {
        return variant;
    }
}
