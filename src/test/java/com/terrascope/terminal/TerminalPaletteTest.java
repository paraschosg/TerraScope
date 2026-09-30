package com.terrascope.terminal;

import com.jediterm.core.Color;
import com.jediterm.terminal.TerminalColor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The colours against the numbers of docs/DESIGN.md §B7. */
class TerminalPaletteTest {

    private static final double EXACT = 0.0;

    /** The design states every ratio cut after the second decimal. */
    private static double cut(double ratio) {
        return Math.floor(ratio * 100) / 100;
    }

    @Test
    void textOnBackgroundHasTheContrastOfTheDesign() {
        assertEquals(12.22, cut(TerminalPalette.contrast(TerminalPalette.TEXT, TerminalPalette.BACKGROUND)), EXACT);
    }

    @Test
    void cursorOnBackgroundHasTheContrastOfTheDesign() {
        assertEquals(4.53, cut(TerminalPalette.contrast(TerminalPalette.CURSOR, TerminalPalette.BACKGROUND)), EXACT);
    }

    @Test
    void selectedTextHasTheContrastOfTheDesign() {
        assertEquals(12.96,
                cut(TerminalPalette.contrast(TerminalPalette.SELECTION_TEXT, TerminalPalette.SELECTION)), EXACT);
    }

    @Test
    void searchHitHasTheContrastOfTheDesign() {
        assertEquals(9.84,
                cut(TerminalPalette.contrast(TerminalPalette.SEARCH_HIT_TEXT, TerminalPalette.SEARCH_HIT)), EXACT);
    }

    @Test
    void everyTextColourIsDarkOnWhite() {
        double lowest = Double.MAX_VALUE;
        for (int index = 0; index < TerminalPalette.INDEXED_COLOURS; index++) {
            double contrast = TerminalPalette.contrast(TerminalPalette.text(index), TerminalPalette.BACKGROUND);
            assertTrue(contrast >= 5.48, "text colour " + index + " has contrast " + contrast);
            lowest = Math.min(lowest, contrast);
        }
        assertEquals(5.48, cut(lowest), EXACT);
    }

    @Test
    void worstPairOfTextAndCellBackgroundIsTheOneOfTheDesign() {
        double lowest = Double.MAX_VALUE;
        for (int text = 0; text < TerminalPalette.INDEXED_COLOURS; text++) {
            for (int background = 0; background < TerminalPalette.INDEXED_COLOURS; background++) {
                lowest = Math.min(lowest, TerminalPalette.contrast(
                        TerminalPalette.text(text), TerminalPalette.cellBackground(background)));
            }
        }
        assertEquals(4.55, cut(lowest), EXACT);
    }

    @Test
    void cellBackgroundsEightToFifteenRepeatZeroToSeven() {
        for (int index = 0; index < 8; index++) {
            assertEquals(TerminalPalette.cellBackground(index), TerminalPalette.cellBackground(index + 8));
        }
    }

    @Test
    void theEmulatorGetsBothTables() {
        for (int index = 0; index < TerminalPalette.INDEXED_COLOURS; index++) {
            TerminalColor indexed = TerminalColor.index(index);
            assertEquals(TerminalPalette.text(index), TerminalPalette.INSTANCE.getForeground(indexed));
            assertEquals(TerminalPalette.cellBackground(index), TerminalPalette.INSTANCE.getBackground(indexed));
        }
    }

    @Test
    void theTablesAreTheOnesOfTheDesign() {
        assertEquals(new Color(0x211F1B), TerminalPalette.text(0));
        assertEquals(new Color(0x7D5A0E), TerminalPalette.text(3));
        assertEquals(new Color(0x524E47), TerminalPalette.text(7));
        assertEquals(new Color(0xB23A2E), TerminalPalette.text(9));
        assertEquals(new Color(0x211F1B), TerminalPalette.text(15));
        assertEquals(new Color(0xEEEBE5), TerminalPalette.cellBackground(0));
        assertEquals(new Color(0xFFFFFF), TerminalPalette.cellBackground(7));
    }

    @Test
    void contrastOfBlackOnWhiteIsTwentyOne() {
        assertEquals(21.0, cut(TerminalPalette.contrast(new Color(0x000000), new Color(0xFFFFFF))), EXACT);
    }

    @Test
    void theLookUsesThePalette() {
        TerminalLook look = new TerminalLook(13);
        assertEquals(TerminalPalette.TEXT, look.getDefaultForeground().toColor());
        assertEquals(TerminalPalette.BACKGROUND, look.getDefaultBackground().toColor());
        assertEquals(TerminalPalette.SELECTION, look.getSelectionColor().getBackground().toColor());
        assertEquals(TerminalPalette.SELECTION_TEXT, look.getSelectionColor().getForeground().toColor());
        assertEquals(TerminalPalette.SEARCH_HIT, look.getFoundPatternColor().getBackground().toColor());
        assertEquals(TerminalPalette.SEARCH_HIT_TEXT, look.getFoundPatternColor().getForeground().toColor());
        assertEquals(TerminalPalette.CURSOR, new TerminalWidget.CursorColouredStyle().getDefaultForeground().toColor());
    }
}
