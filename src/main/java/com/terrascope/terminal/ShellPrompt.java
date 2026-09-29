package com.terrascope.terminal;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises the prompt a shell prints before it reads a command.
 *
 * <p>Known are the prompts the shells print when nobody changed them: PowerShell's
 * {@code PS C:\Users\alex> }, also nested ({@code >>}), while debugging ({@code [DBG]: }) and in a
 * remote session ({@code [server]: }), and the {@code C:\Users\alex>} of the Command Prompt. The
 * continuation prompt {@code >> } and prompts changed by a profile are not recognised.
 */
final class ShellPrompt {

    private static final Pattern POWERSHELL =
            Pattern.compile("^(?:\\[[^\\]]{1,64}]: )?PS [^>]{0,300}>{1,8} ?");

    private static final Pattern COMMAND_PROMPT =
            Pattern.compile("^[A-Za-z]:\\\\[^>]{0,300}>");

    private ShellPrompt() {
    }

    /** The prompt the line starts with, exactly as it stands there. */
    static Optional<String> atStartOf(String line) {
        for (Pattern prompt : new Pattern[] {POWERSHELL, COMMAND_PROMPT}) {
            Matcher matcher = prompt.matcher(line);
            if (matcher.find()) {
                return Optional.of(matcher.group());
            }
        }
        return Optional.empty();
    }
}
