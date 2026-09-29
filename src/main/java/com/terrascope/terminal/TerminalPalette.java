package com.terrascope.terminal;

import com.jediterm.core.Color;
import com.jediterm.terminal.emulator.ColorPalette;

/**
 * Every colour of the terminal, as specified in docs/DESIGN.md §B7. No other class of this
 * package names a colour.
 *
 * <p>The 16 indexed colours come in two tables. As text every one of them is dark, including
 * "yellow" and "white", which PSReadLine uses for commands and numbers; as cell background the
 * same indexes are light tints. Colours a program sends as 24-bit or 256-colour values are shown
 * as sent: their contrast is the program's choice.
 */
final class TerminalPalette extends ColorPalette {

    static final Color BACKGROUND = new Color(0xFFFFFF);
    static final Color TEXT = new Color(0x38352F);
    static final Color CURSOR = new Color(0xB85C3A);
    static final Color SELECTION = new Color(0xF6E0D6);
    static final Color SELECTION_TEXT = new Color(0x211F1B);
    static final Color SEARCH_HIT = new Color(0xE0C681);
    static final Color SEARCH_HIT_TEXT = new Color(0x211F1B);
    static final Color LINK = new Color(0x36566F);

    static final Color SCROLL_TRACK = new Color(0xF6F4F0);
    static final Color SCROLL_THUMB = new Color(0xCFC9BE);
    static final Color SCROLL_THUMB_ACTIVE = new Color(0xABA59B);

    static final Color NOTICE_TEXT = new Color(0x211F1B);
    static final Color NOTICE_ADVICE = new Color(0x6A655D);

    static final int INDEXED_COLOURS = 16;

    static final TerminalPalette INSTANCE = new TerminalPalette();

    private static final Color[] TEXT_COLOURS = {
            new Color(0x211F1B), new Color(0x9A2F2A), new Color(0x4E6A35), new Color(0x7D5A0E),
            new Color(0x36566F), new Color(0x7B4B66), new Color(0x1F6F6D), new Color(0x524E47),
            new Color(0x6A655D), new Color(0xB23A2E), new Color(0x547233), new Color(0x87620F),
            new Color(0x426C88), new Color(0x8E5577), new Color(0x217371), new Color(0x211F1B),
    };

    private static final Color[] CELL_BACKGROUNDS = {
            new Color(0xEEEBE5), new Color(0xF8E6E6), new Color(0xEEF2E6), new Color(0xFAF1DA),
            new Color(0xEAF0F3), new Color(0xF3E9EF), new Color(0xE6F4F3), new Color(0xFFFFFF),
    };

    private TerminalPalette() {
    }

    /** The colour of indexed text, 0..15. */
    static Color text(int index) {
        return TEXT_COLOURS[index];
    }

    /** The colour of an indexed cell background, 0..15; 8..15 repeat 0..7. */
    static Color cellBackground(int index) {
        return CELL_BACKGROUNDS[index % CELL_BACKGROUNDS.length];
    }

    @Override
    protected Color getForegroundByColorIndex(int colorIndex) {
        return text(colorIndex);
    }

    @Override
    protected Color getBackgroundByColorIndex(int colorIndex) {
        return cellBackground(colorIndex);
    }

    /** WCAG 2.x contrast ratio of two colours, 1..21. */
    static double contrast(Color first, Color second) {
        double lighter = Math.max(luminance(first), luminance(second));
        double darker = Math.min(luminance(first), luminance(second));
        return (lighter + 0.05) / (darker + 0.05);
    }

    static java.awt.Color awt(Color colour) {
        return new java.awt.Color(colour.getRed(), colour.getGreen(), colour.getBlue());
    }

    static javafx.scene.paint.Color fx(Color colour) {
        return javafx.scene.paint.Color.rgb(colour.getRed(), colour.getGreen(), colour.getBlue());
    }

    private static double luminance(Color colour) {
        return 0.2126 * linear(colour.getRed()) + 0.7152 * linear(colour.getGreen())
                + 0.0722 * linear(colour.getBlue());
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
