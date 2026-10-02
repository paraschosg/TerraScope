package com.terrascope.terminal;

import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How the options of a terminal become the start of a shell. */
class ShellLaunchTest {

    private static final Path HOME = Path.of("C:\\Users\\alex");
    private static final Shell POWERSHELL = Shell.at(
            Path.of("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe"));
    private static final Map<String, String> INHERITED = Map.of(
            "Path", "C:\\Windows\\System32",
            "SystemRoot", "C:\\Windows",
            "=C:", "C:\\Users\\alex");

    @Test
    void theDefaultsStartInTheHomeFolderUnderTheNameOfTheShell() throws TerminalException {
        ShellLaunch launch = ShellLaunch.plan(POWERSHELL, TerminalOptions.defaults(), INHERITED, HOME);

        assertEquals(POWERSHELL, launch.shell());
        assertEquals(HOME, launch.workingDirectory());
        assertEquals("PowerShell", launch.title());
    }

    @Test
    void theFolderOfTheOptionsIsUsedAsAFullPath() throws TerminalException {
        Path folder = Path.of("C:\\Users\\alex\\captures\\..\\scans");

        ShellLaunch launch = ShellLaunch.plan(POWERSHELL, new TerminalOptions("", folder, Map.of(), ""), INHERITED, HOME);

        assertEquals(Path.of("C:\\Users\\alex\\scans"), launch.workingDirectory());
        assertTrue(launch.workingDirectory().isAbsolute());
    }

    @Test
    void theTitleOfTheOptionsWins() throws TerminalException {
        TerminalOptions options = new TerminalOptions("", null, Map.of(), "  192.168.1.42 ");

        assertEquals("192.168.1.42", ShellLaunch.plan(POWERSHELL, options, INHERITED, HOME).title());
    }

    @Test
    void theShellInheritsTheEnvironmentAndLearnsWhatTheTerminalUnderstands() throws TerminalException {
        Map<String, String> environment = ShellLaunch.plan(POWERSHELL, TerminalOptions.defaults(), INHERITED, HOME)
                .environment();

        assertEquals("C:\\Windows\\System32", environment.get("Path"));
        assertEquals("C:\\Windows", environment.get("SystemRoot"));
        assertEquals("C:\\Users\\alex", environment.get("=C:"));
        assertEquals("xterm-256color", environment.get("TERM"));
        assertEquals(4, environment.size());
    }

    @Test
    void variablesOfTheOptionsAreAddedAndReplaceInheritedOnesWhateverTheirCase() throws TerminalException {
        TerminalOptions options = new TerminalOptions("", null,
                Map.of("TERRASCOPE_TARGET", "192.168.1.42", "term", "dumb", "systemroot_backup", "D:\\"), "");

        Map<String, String> environment = ShellLaunch.plan(POWERSHELL, options, INHERITED, HOME).environment();

        assertEquals("192.168.1.42", environment.get("TERRASCOPE_TARGET"));
        assertEquals("dumb", environment.get("TERM"));
        assertEquals(1, environment.keySet().stream().filter(name -> name.equalsIgnoreCase("term")).count());
        assertEquals("C:\\Windows", environment.get("SystemRoot"));
        assertEquals(6, environment.size());
    }

    @Test
    void foldersOfThePathOfTheOptionsComeAfterTheFoldersOfWindows() throws TerminalException {
        TerminalOptions options = new TerminalOptions("", null,
                Map.of("PATH", "C:\\Program Files (x86)\\Nmap;;c:\\windows\\system32; C:\\Tools "), "");

        Map<String, String> environment = ShellLaunch.plan(POWERSHELL, options, INHERITED, HOME).environment();

        assertEquals("C:\\Windows\\System32;C:\\Program Files (x86)\\Nmap;C:\\Tools", environment.get("PATH"));
        assertEquals(1, environment.keySet().stream().filter(name -> name.equalsIgnoreCase("path")).count());
    }

    @Test
    void aPathOfTheOptionsIsTheWholePathWhenNoneIsInherited() throws TerminalException {
        TerminalOptions options = new TerminalOptions("", null, Map.of("Path", "C:\\Tools"), "");

        Map<String, String> environment = ShellLaunch.plan(POWERSHELL, options, Map.of(), HOME).environment();

        assertEquals("C:\\Tools", environment.get("PATH"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ComSpec", "COMSPEC", "SystemRoot", "windir", "PATHEXT", "psmodulepath"})
    void variablesThatDecideWhichProgramRunsAreNotReplaced(String name) {
        TerminalOptions options = new TerminalOptions("", null, Map.of(name, "C:\\Users\\alex\\Downloads"), "");

        TerminalException refused = assertThrows(TerminalException.class,
                () -> ShellLaunch.plan(POWERSHELL, options, INHERITED, HOME));

        assertTrue(refused.getMessage().contains(name), refused.getMessage());
        assertFalse(refused.advice().isBlank());
    }

    @Test
    void theEnvironmentCannotBeChangedAfterwards() throws TerminalException {
        Map<String, String> environment = ShellLaunch.plan(POWERSHELL, TerminalOptions.defaults(), INHERITED, HOME)
                .environment();

        assertThrows(UnsupportedOperationException.class, () -> environment.put("A", "B"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "A=B", "=C:", "A\u0000B"})
    void aVariableNameWindowsCannotHoldIsRefused(String name) {
        TerminalOptions options = new TerminalOptions("", null, Map.of(name, "value"), "");

        TerminalException refused = assertThrows(TerminalException.class,
                () -> ShellLaunch.plan(POWERSHELL, options, INHERITED, HOME));

        assertFalse(refused.advice().isBlank());
    }

    @Test
    void aValueThatWouldEndTheEnvironmentBlockIsRefused() {
        TerminalOptions options = new TerminalOptions("", null, Map.of("A", "1\u0000B=2"), "");

        assertThrows(TerminalException.class, () -> ShellLaunch.plan(POWERSHELL, options, INHERITED, HOME));
    }

    @Test
    void theShellIsStartedFromAnArgumentList() {
        assertEquals(List.of("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe", "-NoLogo"),
                POWERSHELL.commandLine());
        assertEquals("powershell", POWERSHELL.program());
    }
}
