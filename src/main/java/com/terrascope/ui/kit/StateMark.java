package com.terrascope.ui.kit;

import com.terrascope.model.scan.PortState;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;

/**
 * State marks of DESIGN §E: an 8 px shape plus a word, colour third. "Shape, word, colour":
 * never show a mark without its word unless the word is right beside it.
 *
 * <pre>
 *   StateMark.label(StateMark.Kind.ON, "Online")      // (*) Online
 *   StateMark.port(PortState.FILTERED)                // half disc + "filtered"
 * </pre>
 * Create nodes on the JavaFX thread.
 */
public final class StateMark {

    /** What a mark says. Each kind has one shape and a default tone. */
    public enum Kind {
        /** On, open, online. */ ON(Glyph.DISC, "success"),
        /** Partial, filtered. */ PARTIAL(Glyph.HALF_DISC, "warning"),
        /** Off, closed, offline. */ OFF(Glyph.RING, "neutral"),
        PROBLEM(Glyph.TRIANGLE, "danger"),
        NEW(Glyph.DIAMOND, "new"),
        STOPPED(Glyph.SQUARE, "neutral"),
        /** {@code +} in a diff. */ ADDED(Glyph.PLUS, "success"),
        /** {@code -} in a diff. */ REMOVED(Glyph.DASH, "danger"),
        /** {@code ~} in a diff. */ CHANGED(Glyph.TILDE, "warning"),
        /** Something running: scanning, capturing. */ ACTIVE(Glyph.DISC, "accent"),
        /** Nothing running. */ IDLE(Glyph.RING, "neutral");

        private final Glyph glyph;
        private final String tone;

        Kind(Glyph glyph, String tone) {
            this.glyph = glyph;
            this.tone = tone;
        }

        public Glyph glyph() {
            return glyph;
        }
    }

    private StateMark() {
    }

    /** The 8 px mark alone. */
    public static Region of(Kind kind) {
        Region mark = kind.glyph.mark();
        mark.getStyleClass().add("ts-tone-" + kind.tone);
        return mark;
    }

    /** Mark and word in {@code -ts-text}. */
    public static Label label(Kind kind, String word) {
        Label label = new Label(word, of(kind));
        label.getStyleClass().add("ts-state-label");
        return label;
    }

    /** Swaps the mark and word of a label made by {@link #label}. */
    public static void update(Label label, Kind kind, String word) {
        label.setText(word);
        label.setGraphic(of(kind));
    }

    /** Port state (DESIGN §B4): disc open, half disc filtered kinds, ring closed and unknown; word {@link PortState#label()}. */
    public static Label port(PortState state) {
        Glyph glyph;
        String tone;
        switch (state) {
            case OPEN -> {
                glyph = Glyph.DISC;
                tone = "ts-port-open";
            }
            case FILTERED, OPEN_FILTERED, CLOSED_FILTERED, UNFILTERED -> {
                glyph = Glyph.HALF_DISC;
                tone = "ts-port-filtered";
            }
            default -> {
                glyph = Glyph.RING;
                tone = "ts-port-closed";
            }
        }
        Region mark = glyph.mark();
        mark.getStyleClass().add(tone);
        Label label = new Label(state.label(), mark);
        label.getStyleClass().add("ts-state-label");
        return label;
    }
}
