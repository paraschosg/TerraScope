package com.terrascope.terminal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * What the tap makes of a write to the shell, given what the screen shows when Enter is written
 * and what it shows once the shell has reacted.
 */
class CommandLineTapTest {

    private static final Instant NOW = Instant.parse("2026-09-29T10:15:30Z");
    private static final String ENTER = "\r";
    private static final String ARROW_UP = "\u001b[A";
    private static final String PASTE_BEGINS = "\u001b[200~";
    private static final String PASTE_ENDS = "\u001b[201~";
    private static final String NOTHING = null;

    private final Screen screen = new Screen();
    private final CommandLineTap tap = new CommandLineTap(screen::lineAtCursor, Clock.fixed(NOW, ZoneOffset.UTC));

    static Stream<Arguments> submissions() {
        return Stream.of(
                arguments("typed and echoed",
                        "PS C:\\Users\\alex> Get-Process", ENTER, "PS C:\\Users\\alex> Get-Process", "Get-Process"),
                arguments("text and Enter in one sendText",
                        "PS C:\\Users\\alex>", "Get-Date" + ENTER, "PS C:\\Users\\alex> Get-Date", "Get-Date"),
                arguments("last characters not yet echoed at Enter",
                        "PS C:\\> Get-Proc", ENTER, "PS C:\\> Get-Process", "Get-Process"),
                arguments("recalled from the history",
                        "PS C:\\> nmap -sT -p 80 127.0.0.1", ENTER, "PS C:\\> nmap -sT -p 80 127.0.0.1",
                        "nmap -sT -p 80 127.0.0.1"),
                arguments("completed with Tab",
                        "PS C:\\> Get-ChildItem -Name C", ENTER, "PS C:\\> Get-ChildItem -Name C",
                        "Get-ChildItem -Name C"),
                arguments("a suggestion behind the cursor that the shell removes when it accepts the line",
                        "PS C:\\> git status --short", ENTER, "PS C:\\> git st", "git st"),
                arguments("redirection keeps its angle bracket",
                        "PS C:\\> dir > files.txt", ENTER, "PS C:\\> dir > files.txt", "dir > files.txt"),
                arguments("blanks around the command are dropped",
                        "PS C:\\>    ipconfig   ", ENTER, "PS C:\\>    ipconfig   ", "ipconfig"),
                arguments("Command Prompt",
                        "C:\\Users\\alex>dir /b", ENTER, "C:\\Users\\alex>dir /b", "dir /b"),
                arguments("the line was cleared before it was read again",
                        "PS C:\\> cls", ENTER, "", "cls"),
                arguments("the line was reused by the next prompt",
                        "PS C:\\> cls", ENTER, "PS C:\\>", "cls"),
                arguments("the line was reused by something else",
                        "PS C:\\> cls", ENTER, "Directory: C:\\", "cls"),
                arguments("pasted lines: the first one",
                        "PS C:\\>", "Get-Date" + ENTER + "Get-Process" + ENTER, "PS C:\\> Get-Date", "Get-Date"),
                arguments("a bracketed paste followed by Enter",
                        "PS C:\\>", PASTE_BEGINS + "Get-Date" + PASTE_ENDS + ENTER, "PS C:\\> Get-Date", "Get-Date"),

                arguments("Enter on an empty prompt",
                        "PS C:\\>", ENTER, "PS C:\\>", NOTHING),
                arguments("no Enter",
                        "PS C:\\> Get-Pro", "c", "PS C:\\> Get-Proc", NOTHING),
                arguments("an arrow key is not Enter",
                        "PS C:\\> Get-Date", ARROW_UP, "PS C:\\> Get-Process", NOTHING),
                arguments("line breaks inside a bracketed paste are text",
                        "PS C:\\>", PASTE_BEGINS + "a" + ENTER + "b" + PASTE_ENDS, "PS C:\\> a", NOTHING),
                arguments("a secure prompt shows stars",
                        "pw: *******", ENTER, "pw: *******", NOTHING),
                arguments("a password typed together with Enter into a prompt that does not echo",
                        "alex@server's password:", "hunter2" + ENTER, "alex@server's password:", NOTHING),
                arguments("a password pasted into a prompt that does not echo",
                        "Password:", PASTE_BEGINS + "hunter2" + PASTE_ENDS + ENTER, "Password:", NOTHING),
                arguments("input of a program that echoes",
                        "Name: alex", ENTER, "Name: alex", NOTHING),
                arguments("the continuation prompt",
                        ">> $x", ENTER, ">> $x", NOTHING),
                arguments("typed ahead while a command prints",
                        "Pinging 127.0.0.1 with 32 bytes of data:", "Get-Date" + ENTER, "Reply from 127.0.0.1",
                        NOTHING),
                arguments("a prompt changed by a profile",
                        "alex@desk C:\\Users\\alex $ Get-Date", ENTER, "alex@desk C:\\Users\\alex $ Get-Date",
                        NOTHING));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("submissions")
    void reconstructsTheCommandLine(String name, String shownAtEnter, String written, String shownLater,
                                    String expected) {
        screen.cursorIn(new Line(shownAtEnter));

        Optional<SubmittedLine> submitted = tap.written(bytes(written));
        screen.cursorLine.text = shownLater;

        assertEquals(Optional.ofNullable(expected), submitted.flatMap(SubmittedLine::commandLine));
    }

    @Test
    void nothingIsSubmittedInsideAFullScreenProgram() {
        screen.cursorIn(new Line("PS C:\\> looks like a prompt"));
        screen.alternate = true;

        assertEquals(Optional.empty(), tap.written(bytes(ENTER)));
    }

    @Test
    void aLineCarriesTheTimeOfEnter() {
        screen.cursorIn(new Line("PS C:\\> Get-Date"));

        assertEquals(NOW, tap.written(bytes(ENTER)).orElseThrow().at());
    }

    @Test
    void whatIsWrittenBeforeTheShellMovedOnIsNotACommand() {
        Line prompt = new Line("PS C:\\>");
        screen.cursorIn(prompt);
        Optional<SubmittedLine> first = tap.written(bytes("$secret = Read-Host -AsSecureString" + ENTER));

        prompt.text = "PS C:\\> $secret = Read-Host -AsSec";
        Optional<SubmittedLine> second = tap.written(bytes("hunter2" + ENTER));
        prompt.text = "PS C:\\> $secret = Read-Host -AsSecureString";
        Optional<SubmittedLine> third = tap.written(bytes(ENTER));

        assertEquals(Optional.of("$secret = Read-Host -AsSecureString"), first.flatMap(SubmittedLine::commandLine));
        assertEquals(Optional.empty(), second);
        assertEquals(Optional.empty(), third);
    }

    @Test
    void theNextPromptLineIsSubmittedAgain() {
        screen.cursorIn(new Line("PS C:\\> Get-Date"));
        Optional<SubmittedLine> first = tap.written(bytes(ENTER));

        screen.cursorIn(new Line("PS C:\\> Get-Date"));
        Optional<SubmittedLine> second = tap.written(bytes(ENTER));

        assertEquals(Optional.of("Get-Date"), first.flatMap(SubmittedLine::commandLine));
        assertEquals(Optional.of("Get-Date"), second.flatMap(SubmittedLine::commandLine));
    }

    @Test
    void aClearedScreenMayShowTheNextPromptInTheSameLine() {
        Line top = new Line("PS C:\\> cls");
        screen.cursorIn(top);
        Optional<SubmittedLine> cleared = tap.written(bytes(ENTER));
        assertEquals(Optional.of("cls"), cleared.flatMap(SubmittedLine::commandLine));

        top.text = "PS C:\\> Get-Date";
        Optional<SubmittedLine> next = tap.written(bytes(ENTER));

        assertEquals(Optional.of("Get-Date"), next.flatMap(SubmittedLine::commandLine));
    }

    @Test
    void aSubmittedLineIsCompleteOnceTheCursorHasLeftIt() {
        Line prompt = new Line("PS C:\\>");
        screen.cursorIn(prompt);
        SubmittedLine submitted = tap.written(bytes("Get-Date" + ENTER)).orElseThrow();

        assertFalse(submitted.shellMovedOn(screen.lineAtCursor()));
        prompt.text = "PS C:\\> Get-Date";
        assertFalse(submitted.shellMovedOn(screen.lineAtCursor()));

        screen.cursorIn(new Line(""));
        assertTrue(submitted.shellMovedOn(screen.lineAtCursor()));
        assertEquals(Optional.of("Get-Date"), submitted.commandLine());

        screen.cursorIn(prompt);
        screen.alternate = true;
        assertTrue(submitted.shellMovedOn(screen.lineAtCursor()));
    }

    @Test
    void aLongLineIsCut() {
        screen.cursorIn(new Line("PS C:\\> " + "a".repeat(CommandLineTap.LONGEST_LINE + 500)));

        String command = tap.written(bytes(ENTER)).flatMap(SubmittedLine::commandLine).orElseThrow();

        assertEquals("a".repeat(CommandLineTap.LONGEST_LINE), command);
    }

    @Test
    void aCutNeverSplitsACharacter() {
        String clef = "\uD834\uDD1E";
        screen.cursorIn(new Line("PS C:\\> " + "a".repeat(CommandLineTap.LONGEST_LINE - 1) + clef + "tail"));

        String command = tap.written(bytes(ENTER)).flatMap(SubmittedLine::commandLine).orElseThrow();

        assertEquals("a".repeat(CommandLineTap.LONGEST_LINE - 1), command);
        assertFalse(Character.isHighSurrogate(command.charAt(command.length() - 1)));
    }

    @Test
    void aLineOfExactlyTheLongestLengthIsKept() {
        String longest = "b".repeat(CommandLineTap.LONGEST_LINE);
        screen.cursorIn(new Line("PS C:\\> " + longest));

        Optional<String> command = tap.written(bytes(ENTER)).flatMap(SubmittedLine::commandLine);

        assertTrue(command.isPresent());
        assertEquals(longest, command.get());
    }

    private static byte[] bytes(String written) {
        return written.getBytes(StandardCharsets.UTF_8);
    }

    private static final class Line implements ScreenLine {

        private String text;

        Line(String text) {
            this.text = text;
        }

        @Override
        public String text() {
            return text;
        }

        @Override
        public boolean sameLineAs(ScreenLine other) {
            return this == other;
        }
    }

    private static final class Screen {

        private Line cursorLine;
        private boolean alternate;

        void cursorIn(Line line) {
            this.cursorLine = line;
        }

        Optional<ScreenLine> lineAtCursor() {
            return alternate ? Optional.empty() : Optional.of(cursorLine);
        }
    }
}
