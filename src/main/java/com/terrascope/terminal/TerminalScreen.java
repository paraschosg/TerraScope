package com.terrascope.terminal;

import com.jediterm.terminal.Terminal;
import com.jediterm.terminal.model.TerminalLine;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.util.CharUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** Reads what a terminal shows. Thread-safe: every read holds the lock of the text buffer. */
final class TerminalScreen {

    /** More rows than a line of {@link CommandLineTap#LONGEST_LINE} characters fills at 16 columns. */
    private static final int MOST_ROWS_OF_ONE_LINE = 256;

    private final TerminalTextBuffer buffer;
    private final Terminal terminal;

    TerminalScreen(TerminalTextBuffer buffer, Terminal terminal) {
        this.buffer = buffer;
        this.terminal = terminal;
    }

    /**
     * The line the cursor is in, or nothing while a full-screen program has switched to the
     * alternate screen.
     */
    Optional<ScreenLine> lineAtCursor() {
        buffer.lock();
        try {
            if (buffer.isUsingAlternateBuffer()) {
                return Optional.empty();
            }
            int cursorRow = Math.clamp(terminal.getCursorY() - 1, 0, buffer.getHeight() - 1);
            int first = cursorRow;
            int oldest = -buffer.getHistoryLinesCount();
            while (first > oldest && cursorRow - first < MOST_ROWS_OF_ONE_LINE
                    && buffer.getLine(first - 1).isWrapped()) {
                first--;
            }
            return Optional.of(new Line(rowsOfLineStartingAt(first)));
        } finally {
            buffer.unlock();
        }
    }

    /** Everything in the scroll-back and on the screen, wrapped rows joined, one line per line. */
    String text() {
        StringBuilder text = new StringBuilder();
        buffer.lock();
        try {
            for (int row = -buffer.getHistoryLinesCount(); row < buffer.getHeight(); row++) {
                TerminalLine line = buffer.getLine(row);
                if (line.isWrapped()) {
                    text.append(characters(line));
                } else {
                    text.append(characters(line).stripTrailing()).append('\n');
                }
            }
        } finally {
            buffer.unlock();
        }
        return text.toString().stripTrailing();
    }

    /** Caller holds the lock. Rows are numbered as the buffer does: 0 is the top of the screen. */
    private List<TerminalLine> rowsOfLineStartingAt(int first) {
        List<TerminalLine> rows = new ArrayList<>();
        int row = first;
        rows.add(buffer.getLine(row));
        while (rows.getLast().isWrapped() && row < buffer.getHeight() - 1 && rows.size() < MOST_ROWS_OF_ONE_LINE) {
            row++;
            rows.add(buffer.getLine(row));
        }
        return rows;
    }

    /** Caller holds the lock. Empty when the row was discarded or belongs to the other screen. */
    private OptionalInt whereIs(TerminalLine row) {
        int onScreen = buffer.getScreenLinesStorage().indexOf(row);
        if (onScreen >= 0) {
            return OptionalInt.of(onScreen);
        }
        int inHistory = buffer.getHistoryLinesStorage().indexOf(row);
        return inHistory >= 0 ? OptionalInt.of(inHistory - buffer.getHistoryLinesCount()) : OptionalInt.empty();
    }

    /** The text of a row without the placeholder the emulator stores behind every wide character. */
    private static String characters(TerminalLine row) {
        return row.getText().replace(String.valueOf(CharUtils.DWC), "");
    }

    private final class Line implements ScreenLine {

        private final TerminalLine firstRow;
        private final List<TerminalLine> rowsWhenRead;

        Line(List<TerminalLine> rows) {
            this.firstRow = rows.getFirst();
            this.rowsWhenRead = List.copyOf(rows);
        }

        /** Follows the line into rows it has wrapped into since; falls back to the rows it had. */
        @Override
        public String text() {
            StringBuilder text = new StringBuilder();
            buffer.lock();
            try {
                OptionalInt first = whereIs(firstRow);
                List<TerminalLine> rows = first.isPresent() ? rowsOfLineStartingAt(first.getAsInt()) : rowsWhenRead;
                for (TerminalLine row : rows) {
                    text.append(characters(row));
                }
            } finally {
                buffer.unlock();
            }
            return text.toString().stripTrailing();
        }

        @Override
        public boolean sameLineAs(ScreenLine other) {
            return other instanceof Line line && firstRow == line.firstRow;
        }
    }
}
