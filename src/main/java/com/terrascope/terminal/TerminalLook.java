package com.terrascope.terminal;

import com.jediterm.terminal.HyperlinkStyle;
import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.emulator.ColorPalette;
import com.jediterm.terminal.model.TerminalTypeAheadSettings;
import com.jediterm.terminal.ui.TerminalActionPresentation;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;

import javax.swing.KeyStroke;
import java.awt.Font;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;

/**
 * How every terminal looks and which keys it keeps for itself: Consolas in the size from the
 * settings, the colours of {@link TerminalPalette}, Windows keys for copy and paste.
 *
 * <p>One instance serves all terminals. The font size may be changed from any thread; a terminal
 * shows it after {@link TerminalWidget#lookChanged()}.
 */
final class TerminalLook extends DefaultSettingsProvider {

    static final String FONT_FAMILY = "Consolas";

    private static final float LINE_SPACING = 1.1f;
    private static final int SCROLLBACK_LINES = 10_000;

    private volatile int fontSize;

    /** @param fontSize in points, as in {@code UserSettings.terminalFontSize} */
    TerminalLook(int fontSize) {
        this.fontSize = fontSize;
    }

    void fontSize(int points) {
        this.fontSize = points;
    }

    /** Consolas, or the platform's monospaced font where Consolas is not installed. */
    @Override
    public Font getTerminalFont() {
        Font consolas = new Font(FONT_FAMILY, Font.PLAIN, fontSize);
        return consolas.getFamily().equals(FONT_FAMILY) ? consolas : new Font(Font.MONOSPACED, Font.PLAIN, fontSize);
    }

    @Override
    public float getTerminalFontSize() {
        return fontSize;
    }

    @Override
    public float getLineSpacing() {
        return LINE_SPACING;
    }

    @Override
    public ColorPalette getTerminalColorPalette() {
        return TerminalPalette.INSTANCE;
    }

    @Override
    public TerminalColor getDefaultForeground() {
        return new TerminalColor(TerminalPalette.TEXT);
    }

    @Override
    public TerminalColor getDefaultBackground() {
        return new TerminalColor(TerminalPalette.BACKGROUND);
    }

    /** Deprecated by JediTerm 3.76, which still reads it when it creates a widget. */
    @SuppressWarnings("deprecation")
    @Override
    public TextStyle getDefaultStyle() {
        return new TextStyle(getDefaultForeground(), getDefaultBackground());
    }

    @Override
    public TextStyle getSelectionColor() {
        return new TextStyle(new TerminalColor(TerminalPalette.SELECTION_TEXT),
                new TerminalColor(TerminalPalette.SELECTION));
    }

    @Override
    public boolean useInverseSelectionColor() {
        return false;
    }

    @Override
    public TextStyle getFoundPatternColor() {
        return new TextStyle(new TerminalColor(TerminalPalette.SEARCH_HIT_TEXT),
                new TerminalColor(TerminalPalette.SEARCH_HIT));
    }

    @Override
    public TextStyle getHyperlinkColor() {
        return new TextStyle(new TerminalColor(TerminalPalette.LINK), new TerminalColor(TerminalPalette.BACKGROUND));
    }

    @Override
    public HyperlinkStyle.HighlightMode getHyperlinkHighlightingMode() {
        return HyperlinkStyle.HighlightMode.HOVER;
    }

    @Override
    public boolean audibleBell() {
        return false;
    }

    @Override
    public int getBufferMaxLinesCount() {
        return SCROLLBACK_LINES;
    }

    /**
     * Off: a prediction paints what was typed before the shell echoes it, so it would also paint
     * what is typed into a prompt that does not echo, and it would make the screen say something
     * the shell never said.
     */
    @Override
    public TerminalTypeAheadSettings getTypeAheadSettings() {
        TerminalTypeAheadSettings defaults = TerminalTypeAheadSettings.DEFAULT;
        return new TerminalTypeAheadSettings(false, defaults.getLatencyThreshold(), defaults.getTypeAheadStyle());
    }

    /** Ctrl+C copies while text is selected and interrupts otherwise; Ctrl+Shift+C; Ctrl+Insert. */
    @Override
    public TerminalActionPresentation getCopyActionPresentation() {
        return new TerminalActionPresentation("Copy", List.of(
                KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK),
                KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
                KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, InputEvent.CTRL_DOWN_MASK)));
    }

    /** Ctrl+V, Ctrl+Shift+V, Shift+Insert. */
    @Override
    public TerminalActionPresentation getPasteActionPresentation() {
        return new TerminalActionPresentation("Paste", List.of(
                KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK),
                KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
                KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, InputEvent.SHIFT_DOWN_MASK)));
    }
}
