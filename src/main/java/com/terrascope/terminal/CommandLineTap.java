package com.terrascope.terminal;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Notices when a command line is submitted to the shell and reconstructs its text.
 *
 * <p>The tap watches what is written to the shell, but it never takes the text of a command from
 * there. Enter tells it <em>when</em> a line is submitted; <em>what</em> was submitted it reads
 * from the screen: the line the cursor is in must start with a shell prompt
 * ({@link ShellPrompt}), and the command is what the shell itself displays after that prompt.
 * Because the shell needs a moment to display what was typed last, the line is read again once
 * the shell has moved the cursor out of it ({@link SubmittedLine#shellMovedOn},
 * {@link SubmittedLine#commandLine()}).
 *
 * <p><b>Reconstructed correctly</b>, because the shell shows them on the prompt line: typed and
 * edited text, a line recalled from the history (arrow keys, F8, Ctrl+R), words completed with
 * Tab, text pasted into the line, text typed by {@code sendText}.
 *
 * <p><b>Never published:</b> anything the shell does not echo. What is typed into a password
 * prompt, into {@code Read-Host -AsSecureString} or into any other program is not on a prompt
 * line of the shell, so it cannot become the text of a command; a test types a password into
 * {@code Read-Host -AsSecureString} in a real terminal and finds it neither published nor on the
 * screen. A program that prints a prompt looking like the shell's ({@code PS C:\>}) gets what is
 * shown after it published: echoed text as typed, a secure prompt's stars as stars.
 *
 * <p><b>Not reconstructed:</b>
 * <ul>
 * <li>Pasted text of several lines, and several lines in one {@code sendText}: only the first
 *     line is published, because the later ones are written before the shell has shown the
 *     prompt they will be typed at. The same holds for a line submitted before the shell has
 *     moved on from the previous one.</li>
 * <li>A command entered over several lines: the first line is published when it is submitted,
 *     the lines at the continuation prompt {@code >> } are not.</li>
 * <li>Commands at a prompt changed by a profile, lines typed ahead while another command is
 *     still running, and lines sent before the shell has shown its first prompt: there is no
 *     known prompt in front of them at the moment of Enter. They run, but are not published.</li>
 * <li>Anything submitted inside a full-screen program (alternate screen).</li>
 * <li>More than {@value #LONGEST_LINE} characters: the text is cut there.</li>
 * <li>A line the shell cleared from the screen before it had displayed it, as {@code cls} does
 *     to its own line when text and Enter arrive in one {@code sendText}.</li>
 * </ul>
 *
 * <p>Not thread-safe; called from the one thread that writes to the shell.
 */
final class CommandLineTap {

    /** No published command line is longer than this many characters. */
    static final int LONGEST_LINE = 4_096;

    private static final byte ENTER = '\r';
    private static final byte[] PASTE_BEGINS = "\u001b[200~".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PASTE_ENDS = "\u001b[201~".getBytes(StandardCharsets.US_ASCII);

    private final Supplier<Optional<ScreenLine>> lineAtCursor;
    private final Clock clock;
    private SubmittedLine previous;

    /** @param lineAtCursor the line the cursor is in; empty while the alternate screen is shown */
    CommandLineTap(Supplier<Optional<ScreenLine>> lineAtCursor, Clock clock) {
        this.lineAtCursor = lineAtCursor;
        this.clock = clock;
    }

    /**
     * Looks at the bytes of one write to the shell, before the shell receives them.
     *
     * @return the line being submitted, when the bytes contain Enter and the cursor is in a
     *         prompt line the shell has not been given Enter for yet
     */
    Optional<SubmittedLine> written(byte[] bytes) {
        if (!submits(bytes)) {
            return Optional.empty();
        }
        Optional<ScreenLine> line = lineAtCursor.get();
        if (line.isEmpty()) {
            return Optional.empty();
        }
        String shown = line.get().text();
        Optional<String> prompt = ShellPrompt.atStartOf(shown);
        if (prompt.isEmpty() || isStillThePreviousLine(line.get(), shown)) {
            return Optional.empty();
        }
        previous = new SubmittedLine(line.get(), prompt.get(), shown, clock.instant());
        return Optional.of(previous);
    }

    /**
     * True while the shell has not moved on: the cursor is in the line submitted last and the
     * line still begins with what it showed then, so what it gains is the echo of that line.
     */
    private boolean isStillThePreviousLine(ScreenLine line, String shown) {
        return previous != null && previous.isLine(line) && shown.startsWith(previous.shownWhenSubmitted());
    }

    /** Enter outside of a bracketed paste, where a line break is text and not a key. */
    private static boolean submits(byte[] bytes) {
        boolean pasting = false;
        int at = 0;
        while (at < bytes.length) {
            if (startsWith(bytes, at, PASTE_BEGINS)) {
                pasting = true;
                at += PASTE_BEGINS.length;
            } else if (startsWith(bytes, at, PASTE_ENDS)) {
                pasting = false;
                at += PASTE_ENDS.length;
            } else if (bytes[at] == ENTER && !pasting) {
                return true;
            } else {
                at++;
            }
        }
        return false;
    }

    private static boolean startsWith(byte[] bytes, int at, byte[] sequence) {
        if (bytes.length - at < sequence.length) {
            return false;
        }
        for (int i = 0; i < sequence.length; i++) {
            if (bytes[at + i] != sequence[i]) {
                return false;
            }
        }
        return true;
    }
}
