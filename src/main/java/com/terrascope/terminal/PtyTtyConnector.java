package com.terrascope.terminal;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.ProcessTtyConnector;
import com.jediterm.terminal.TtyConnectorResizeStrategy;
import com.jediterm.terminal.TtyConnectorResizeStrategyProvider;
import com.pty4j.PtyProcess;
import com.pty4j.WinSize;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

/**
 * Connects a shell behind a pseudo console to the terminal emulator: bytes in both directions as
 * UTF-8, and the size of the terminal grid.
 *
 * <p>Everything written to the shell passes {@link #write(byte[])}, one call per key press, paste
 * or {@code sendText}; an input tap can watch those calls.
 */
final class PtyTtyConnector extends ProcessTtyConnector implements TtyConnectorResizeStrategyProvider {

    static final int MOST_COLUMNS = 2_000;
    static final int MOST_ROWS = 1_000;

    private final PtyProcess process;
    private final String name;
    private volatile Consumer<byte[]> inputTap = bytes -> { };

    PtyTtyConnector(PtyProcess process, List<String> commandLine, String name) {
        super(process, StandardCharsets.UTF_8, commandLine);
        this.process = process;
        this.name = name;
    }

    /**
     * Sets who sees the bytes of every write before the shell does. The tap runs on the writing
     * thread and must not block; a tap that throws is logged and the bytes are written anyway.
     */
    void tapInput(Consumer<byte[]> tap) {
        this.inputTap = tap;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public void write(byte[] bytes) throws IOException {
        try {
            inputTap.accept(bytes);
        } catch (RuntimeException e) {
            System.getLogger(PtyTtyConnector.class.getName()).log(Level.WARNING, "Input tap failed", e);
        }
        super.write(bytes);
    }

    /**
     * Gives the pseudo console the size of the grid, at least one cell and at most
     * {@value #MOST_COLUMNS} columns by {@value #MOST_ROWS} rows: more than the widest screens
     * show, and a bound on the memory the console host spends on its buffer.
     */
    @Override
    public void resize(TermSize size) {
        if (!process.isAlive()) {
            return;
        }
        try {
            process.setWinSize(bounded(size));
        } catch (RuntimeException e) {
            System.getLogger(PtyTtyConnector.class.getName())
                    .log(Level.INFO, "The pseudo console of " + name + " refused the size " + size, e);
        }
    }

    static WinSize bounded(TermSize size) {
        return new WinSize(Math.clamp(size.getColumns(), 1, MOST_COLUMNS), Math.clamp(size.getRows(), 1, MOST_ROWS));
    }

    /**
     * The pseudo console repaints the whole screen after a resize. Postponed, the repaint lands on
     * a buffer that already has the new size.
     */
    @Override
    public TtyConnectorResizeStrategy getResizeStrategy() {
        return TtyConnectorResizeStrategy.POSTPONED;
    }
}
