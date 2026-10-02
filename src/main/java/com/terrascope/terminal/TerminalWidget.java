package com.terrascope.terminal;

import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TerminalCopyPasteHandler;
import com.jediterm.terminal.TerminalExecutorServiceManager;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.TerminalAction;
import com.jediterm.terminal.ui.TerminalPanel;
import com.jediterm.terminal.ui.settings.SettingsProvider;
import com.terrascope.core.Threads;

import javax.swing.JScrollBar;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * The JediTerm widget as TerraScope uses it. Create and use it on the Swing event thread.
 *
 * <p>It differs from the stock widget where the stock widget does not fit:
 * <ul>
 * <li>key events coming through a SwingNode are repaired ({@link SwingNodeKeys});</li>
 * <li>its threads are daemon threads, so a terminal that was never disposed cannot keep the
 *     app from ending;</li>
 * <li>the block cursor has the colour of the design instead of the text colour;</li>
 * <li>the emulator's own "Clear Buffer" is gone: it empties the emulator without telling the
 *     pseudo console, which keeps painting at positions of a screen the emulator no longer has.
 *     Ctrl+L and {@code cls} go to the shell, which clears both;</li>
 * <li>the scroll bar is flat.</li>
 * </ul>
 */
final class TerminalWidget extends JediTermWidget {

    private final TerminalCopyPasteHandler clipboard;

    /** @param clipboard where copy puts text and paste takes it from */
    TerminalWidget(TerminalLook look, TerminalCopyPasteHandler clipboard) {
        this.clipboard = clipboard;
        super(ShellProcess.INITIAL_COLUMNS, ShellProcess.INITIAL_ROWS, look);
    }

    /** Types text into the shell as if the user had typed it. Any thread; never blocks. */
    void type(String text) {
        getTerminalPanel().getTerminalOutputStream().sendString(text, false);
    }

    /** Shows the font of the look again after its size changed, and fits the grid to it. */
    void lookChanged() {
        ((Panel) getTerminalPanel()).fontChanged();
    }

    @Override
    protected JScrollBar createScrollBar() {
        JScrollBar bar = new JScrollBar();
        bar.setUI(new FlatScrollBarUI());
        return bar;
    }

    @Override
    protected StyleState createDefaultStyle() {
        StyleState style = new CursorColouredStyle();
        style.setDefaultStyle(defaultStyle(mySettingsProvider));
        return style;
    }

    @SuppressWarnings("deprecation")
    private static com.jediterm.terminal.TextStyle defaultStyle(SettingsProvider settings) {
        return settings.getDefaultStyle();
    }

    @Override
    protected TerminalPanel createTerminalPanel(SettingsProvider settings, StyleState style,
                                                TerminalTextBuffer buffer) {
        return new Panel(settings, buffer, style, clipboard);
    }

    @Override
    protected TerminalExecutorServiceManager createExecutorServiceManager() {
        return new DaemonExecutors();
    }

    /**
     * JediTerm 3.76 paints the block cursor as the inverse of the cell under it and takes the
     * colour of cells without a colour of their own from {@link #getDefaultForeground()}, which
     * it asks for nothing else. On coloured text the cursor keeps the colour of that text.
     */
    static final class CursorColouredStyle extends StyleState {

        @Override
        public TerminalColor getDefaultForeground() {
            return new TerminalColor(TerminalPalette.CURSOR);
        }
    }

    private static final class Panel extends TerminalPanel {

        private final TerminalCopyPasteHandler clipboard;
        private final String clearBuffer;

        Panel(SettingsProvider settings, TerminalTextBuffer buffer, StyleState style,
              TerminalCopyPasteHandler clipboard) {
            this.clipboard = clipboard;
            this.clearBuffer = settings.getClearBufferActionPresentation().getName();
            super(settings, buffer, style);
        }

        @Override
        protected TerminalCopyPasteHandler createCopyPasteHandler() {
            return clipboard;
        }

        @Override
        public void processKeyEvent(KeyEvent event) {
            SwingNodeKeys.normalize(event);
            super.processKeyEvent(event);
        }

        @Override
        public List<TerminalAction> getActions() {
            return super.getActions().stream()
                    .filter(action -> !action.getName().equals(clearBuffer))
                    .toList();
        }

        void fontChanged() {
            reinitFontAndResize();
            repaint();
        }
    }

    /** The executors of one widget, on daemon threads. */
    private static final class DaemonExecutors implements TerminalExecutorServiceManager {

        private final ScheduledExecutorService single =
                Executors.newSingleThreadScheduledExecutor(Threads.daemon("terrascope-terminal-write-"));
        private final ExecutorService unbounded =
                Executors.newCachedThreadPool(Threads.daemon("terrascope-terminal-read-"));

        @Override
        public ScheduledExecutorService getSingleThreadScheduledExecutor() {
            return single;
        }

        @Override
        public ExecutorService getUnboundedExecutorService() {
            return unbounded;
        }

        @Override
        public void shutdownWhenAllExecuted() {
            if (!single.isShutdown()) {
                single.execute(single::shutdown);
            }
            unbounded.shutdown();
        }
    }
}
