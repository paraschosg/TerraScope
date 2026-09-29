package com.terrascope.terminal;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/** A flat scroll bar without arrow buttons, in the colours of {@link TerminalPalette}. */
final class FlatScrollBarUI extends BasicScrollBarUI {

    private static final int WIDTH = 12;
    private static final int SHORTEST = 48;
    private static final int THUMB_INSET_ACROSS = 3;
    private static final int THUMB_INSET_ALONG = 2;
    private static final int THUMB_ARC = 6;

    @Override
    protected void configureScrollBarColors() {
        trackColor = TerminalPalette.awt(TerminalPalette.SCROLL_TRACK);
        thumbColor = TerminalPalette.awt(TerminalPalette.SCROLL_THUMB);
    }

    @Override
    protected JButton createDecreaseButton(int orientation) {
        return noButton();
    }

    @Override
    protected JButton createIncreaseButton(int orientation) {
        return noButton();
    }

    private static JButton noButton() {
        JButton button = new JButton();
        Dimension nothing = new Dimension(0, 0);
        button.setPreferredSize(nothing);
        button.setMinimumSize(nothing);
        button.setMaximumSize(nothing);
        button.setFocusable(false);
        return button;
    }

    @Override
    public Dimension getPreferredSize(JComponent component) {
        return new Dimension(WIDTH, SHORTEST);
    }

    @Override
    protected void paintTrack(Graphics graphics, JComponent component, Rectangle track) {
        graphics.setColor(trackColor);
        graphics.fillRect(track.x, track.y, track.width, track.height);
    }

    @Override
    protected void paintThumb(Graphics graphics, JComponent component, Rectangle thumb) {
        if (thumb.isEmpty() || !scrollbar.isEnabled()) {
            return;
        }
        Graphics2D smooth = (Graphics2D) graphics.create();
        try {
            smooth.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            smooth.setColor(isDragging || isThumbRollover()
                    ? TerminalPalette.awt(TerminalPalette.SCROLL_THUMB_ACTIVE)
                    : thumbColor);
            smooth.fillRoundRect(thumb.x + THUMB_INSET_ACROSS, thumb.y + THUMB_INSET_ALONG,
                    thumb.width - 2 * THUMB_INSET_ACROSS, thumb.height - 2 * THUMB_INSET_ALONG,
                    THUMB_ARC, THUMB_ARC);
        } finally {
            smooth.dispose();
        }
    }
}
