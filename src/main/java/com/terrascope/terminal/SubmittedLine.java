package com.terrascope.terminal;

import java.time.Instant;
import java.util.Optional;

/**
 * A prompt line of the shell at the moment Enter was written to it. Thread-safe.
 *
 * <p>When Enter is written, the shell may not yet have displayed what was typed just before, and
 * text sent together with Enter cannot be on the screen at all. The shell displays both in the
 * line before it moves on, so the line is worth reading a second time.
 */
final class SubmittedLine {

    private final ScreenLine line;
    private final String prompt;
    private final String shownWhenSubmitted;
    private final Instant at;

    /**
     * @param prompt             the prompt the line starts with
     * @param shownWhenSubmitted the text of the line when Enter was written
     */
    SubmittedLine(ScreenLine line, String prompt, String shownWhenSubmitted, Instant at) {
        this.line = line;
        this.prompt = prompt;
        this.shownWhenSubmitted = shownWhenSubmitted;
        this.at = at;
    }

    /** When Enter was written. */
    Instant at() {
        return at;
    }

    String shownWhenSubmitted() {
        return shownWhenSubmitted;
    }

    boolean isLine(ScreenLine other) {
        return line.sameLineAs(other);
    }

    /**
     * True once the shell has moved the cursor out of this line, or a full-screen program has
     * taken the screen ({@code cursorLine} empty): what was typed before Enter is displayed.
     *
     * @param cursorLine the line the cursor is in now
     */
    boolean shellMovedOn(Optional<ScreenLine> cursorLine) {
        return cursorLine.isEmpty() || !line.sameLineAs(cursorLine.get());
    }

    /**
     * The command the shell displays after the prompt, read now; what the line showed when Enter
     * was written if the line has been cleared or reused since. Empty when nothing but the
     * prompt was submitted. At most {@link CommandLineTap#LONGEST_LINE} characters.
     */
    Optional<String> commandLine() {
        String command = after(prompt, line.text());
        if (command.isEmpty()) {
            command = after(prompt, shownWhenSubmitted);
        }
        return command.isEmpty() ? Optional.empty() : Optional.of(cut(command));
    }

    private static String after(String prompt, String shown) {
        return shown.startsWith(prompt) ? shown.substring(prompt.length()).strip() : "";
    }

    private static String cut(String command) {
        if (command.length() <= CommandLineTap.LONGEST_LINE) {
            return command;
        }
        int end = CommandLineTap.LONGEST_LINE;
        if (Character.isHighSurrogate(command.charAt(end - 1))) {
            end--;
        }
        return command.substring(0, end);
    }
}
