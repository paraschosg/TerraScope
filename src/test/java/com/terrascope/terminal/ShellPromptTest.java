package com.terrascope.terminal;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ShellPromptTest {

    private static final String NONE = null;

    static Stream<Arguments> lines() {
        return Stream.of(
                arguments("PS C:\\Users\\alex> Get-Process", "PS C:\\Users\\alex> "),
                arguments("PS C:\\Users\\alex>", "PS C:\\Users\\alex>"),
                arguments("PS C:\\> dir > files.txt", "PS C:\\> "),
                arguments("PS C:\\Program Files (x86)\\Nmap> .\\nmap.exe -sT 127.0.0.1",
                        "PS C:\\Program Files (x86)\\Nmap> "),
                arguments("PS HKLM:\\SOFTWARE> dir", "PS HKLM:\\SOFTWARE> "),
                arguments("PS Microsoft.PowerShell.Core\\FileSystem::\\\\server\\share> dir",
                        "PS Microsoft.PowerShell.Core\\FileSystem::\\\\server\\share> "),
                arguments("PS C:\\>> $x", "PS C:\\>> "),
                arguments("[DBG]: PS C:\\Users\\alex>> $x", "[DBG]: PS C:\\Users\\alex>> "),
                arguments("[server01]: PS C:\\Users\\alex\\Documents> hostname",
                        "[server01]: PS C:\\Users\\alex\\Documents> "),
                arguments("C:\\Users\\alex>dir /b", "C:\\Users\\alex>"),
                arguments("d:\\>ver", "d:\\>"),
                arguments(">> }", NONE),
                arguments("", NONE),
                arguments("pw: *******", NONE),
                arguments("alex@server's password:", NONE),
                arguments("Password for user alex:", NONE),
                arguments("  PS C:\\> indented output", NONE),
                arguments("PSC:\\> no blank after PS", NONE),
                arguments("Directory: C:\\Users\\alex", NONE),
                arguments(">>> print(1)", NONE),
                arguments("alex@host:~$ ls", NONE));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("lines")
    void findsThePromptAtTheStartOfALine(String line, String prompt) {
        assertEquals(Optional.ofNullable(prompt), ShellPrompt.atStartOf(line));
    }
}
