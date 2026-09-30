package com.terrascope.terminal;

import com.terrascope.model.Availability;
import com.terrascope.service.TerminalException;
import com.terrascope.terminal.ShellSearch.Found;
import com.terrascope.terminal.ShellSearch.Missing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShellLocatorTest {

    @TempDir
    Path computer;

    private final Map<String, String> environment = new HashMap<>();
    private final ShellLocator locator = new ShellLocator(environment::get);
    private Path powerShell;

    @BeforeEach
    void installWindowsPowerShell() throws IOException {
        Path windows = computer.resolve("Windows");
        powerShell = file(windows.resolve("System32").resolve("WindowsPowerShell").resolve("v1.0")
                .resolve("powershell.exe"));
        environment.put("SystemRoot", windows.toString());
    }

    @Test
    void withoutAnyPathItIsWindowsPowerShellUnderSystemRoot() {
        Shell shell = found(locator.locate("", ""));

        assertEquals(powerShell, shell.executable());
        assertEquals(List.of("-NoLogo"), shell.arguments());
        assertEquals("PowerShell", shell.name());
        assertEquals(List.of(powerShell.toString(), "-NoLogo"), shell.commandLine());
    }

    @Test
    void windirServesWhenSystemRootIsNotSet() {
        environment.put("windir", environment.remove("SystemRoot"));

        assertEquals(powerShell, found(locator.locate("", "")).executable());
    }

    @Test
    void thePathVariableIsNeverAsked() throws IOException {
        Path elsewhere = file(computer.resolve("elsewhere").resolve("powershell.exe"));
        environment.put("PATH", elsewhere.getParent().toString());
        environment.put("Path", elsewhere.getParent().toString());
        Files.delete(powerShell);

        Missing missing = assertInstanceOf(Missing.class, locator.locate("", ""));

        assertEquals("PowerShell was not found", missing.title());
        assertTrue(missing.reason().contains(powerShell.toString()), missing.reason());
        assertEquals("Set the path of a shell in Settings, Engines.", missing.advice());
    }

    @Test
    void aComputerThatDoesNotSayWhereWindowsIsHasNoPowerShell() {
        environment.clear();

        Missing missing = assertInstanceOf(Missing.class, locator.locate("", ""));

        assertEquals("PowerShell was not found", missing.title());
        assertFalse(missing.advice().isBlank());
    }

    @Test
    void aWindowsFolderThatIsNotAFullPathIsNotFollowed() {
        environment.put("SystemRoot", "Windows");

        Missing missing = assertInstanceOf(Missing.class, locator.locate("", ""));

        assertTrue(missing.reason().contains("\"Windows\""), missing.reason());
    }

    @Test
    void theShellOfTheSettingsComesBeforePowerShell() throws IOException {
        Path pwsh = file(computer.resolve("Program Files").resolve("PowerShell").resolve("7").resolve("pwsh.exe"));

        Shell shell = found(locator.locate("", pwsh.toString()));

        assertEquals(pwsh, shell.executable());
        assertEquals(List.of("-NoLogo"), shell.arguments());
        assertEquals("PowerShell", shell.name());
    }

    @Test
    void theShellOfTheOptionsComesBeforeTheShellOfTheSettings() throws IOException {
        Path pwsh = file(computer.resolve("pwsh.exe"));
        Path cmd = file(computer.resolve("Windows").resolve("System32").resolve("cmd.exe"));

        Shell shell = found(locator.locate("  " + cmd + "  ", pwsh.toString()));

        assertEquals(cmd, shell.executable());
        assertEquals(List.of(), shell.arguments());
        assertEquals("Command Prompt", shell.name());
    }

    @Test
    void anotherProgramIsCalledByItsFileName() throws IOException {
        Path other = file(computer.resolve("tools").resolve("Nu.EXE"));

        Shell shell = found(locator.locate(other.toString(), ""));

        assertEquals("nu", shell.name());
        assertEquals(List.of(), shell.arguments());
    }

    @Test
    void aPathIsNormalized() throws IOException {
        Path pwsh = file(computer.resolve("pwsh.exe"));

        Shell shell = found(locator.locate(computer.resolve("tools").resolve("..").resolve("pwsh.exe").toString(), ""));

        assertEquals(pwsh, shell.executable());
    }

    @Test
    void aShellThatWasAskedForAndDoesNotExistIsNotReplacedByPowerShell() {
        Path gone = computer.resolve("gone").resolve("pwsh.exe");

        Missing missing = assertInstanceOf(Missing.class, locator.locate("", gone.toString()));

        assertEquals("The shell was not found", missing.title());
        assertEquals("There is no file " + gone + ".", missing.reason());
        assertTrue(missing.advice().contains("Settings, Engines"), missing.advice());
    }

    @Test
    void aFolderIsNotAShell() {
        Missing missing = assertInstanceOf(Missing.class, locator.locate(computer.toString(), ""));

        assertEquals("The shell was not found", missing.title());
    }

    @Test
    void aBareFileNameIsNotLookedUpAnywhere() throws IOException {
        Path relative = Path.of("target", "shell-locator-test", "powershell.exe");
        file(relative.toAbsolutePath());

        for (String bare : List.of("powershell.exe", "pwsh", relative.toString(), Path.of(".").resolve(relative).toString())) {
            Missing missing = assertInstanceOf(Missing.class, locator.locate(bare, ""), bare);
            assertEquals("The shell path is not a full path", missing.title(), bare);
            assertTrue(missing.reason().contains(bare), missing.reason());
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aPathWindowsCannotReadIsReported() {
        Missing missing = assertInstanceOf(Missing.class, locator.locate("C:\\shells\\\"pwsh\".exe", ""));

        assertEquals("The shell path is not valid", missing.title());
    }

    @Test
    void aFoundShellIsAvailable() {
        Availability availability = locator.locate("", "").availability();

        assertTrue(availability.available());
        assertEquals("PowerShell", availability.title());
        assertEquals("", availability.reason());
        assertEquals("", availability.advice());
    }

    @Test
    void aMissingShellSaysPlainlyWhatToDo() throws IOException {
        Files.delete(powerShell);
        ShellSearch search = locator.locate("", "");

        Availability availability = search.availability();
        TerminalException failure = assertThrows(TerminalException.class, search::shellOrThrow);

        assertFalse(availability.available());
        assertEquals("PowerShell was not found", availability.title());
        assertEquals("TerraScope looked for " + powerShell + ".", availability.reason());
        assertEquals("Set the path of a shell in Settings, Engines.", availability.advice());
        assertEquals("PowerShell was not found. TerraScope looked for " + powerShell + ".", failure.getMessage());
        assertEquals("Set the path of a shell in Settings, Engines.", failure.advice());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void onThisComputerWindowsPowerShellIsFound() {
        Shell shell = found(ShellLocator.ofThisComputer().locate("", ""));

        assertTrue(shell.executable().isAbsolute());
        assertTrue(Files.isRegularFile(shell.executable()));
        assertTrue(shell.executable().endsWith(
                Path.of("System32", "WindowsPowerShell", "v1.0", "powershell.exe")), shell.executable().toString());
    }

    private static Shell found(ShellSearch search) {
        return assertInstanceOf(Found.class, search, search.toString()).shell();
    }

    private static Path file(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        if (!Files.exists(path)) {
            Files.createFile(path);
        }
        return path;
    }
}
