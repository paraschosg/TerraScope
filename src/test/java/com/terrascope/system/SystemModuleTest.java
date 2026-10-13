package com.terrascope.system;

import com.terrascope.model.system.SystemLoad;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.service.SystemInfoException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemModuleTest {

    private static final Clock CLOCK = Clock.fixed(ReportAssemblerTest.NOW, ZoneOffset.UTC);

    private static SystemModule module(SystemModule.CimSource cim) {
        return SystemModule.of(cim, ReportAssemblerTest::jvm, CLOCK, ZoneOffset.UTC,
                () -> Optional.of(Duration.ofMinutes(90)));
    }

    @Test
    void aFullReportFromTheScript() throws Exception {
        String json = ReportAssemblerTest.fixture().toString();
        SystemReport report = module(() -> new SystemModule.CimSource.Result(json, "")).systemInfo().report();
        assertTrue(report.complete());
        assertEquals("TOWER-01", report.summary().computerName());
        assertEquals(Duration.ofMinutes(90), report.summary().uptime(), "GetTickCount64 wins over the boot time");
        assertEquals(ReportAssemblerTest.NOW, report.takenAt());
        assertTrue(report.fieldCount() > 80);
    }

    @Test
    void whenTheScriptFailsTheReportSaysWhyAndStillShowsWhatJavaKnows() throws Exception {
        SystemReport report = module(() -> new SystemModule.CimSource.Result(null,
                "Windows Management Instrumentation did not answer within 30 seconds")).systemInfo().report();
        assertFalse(report.complete());
        assertEquals("Windows Management Instrumentation did not answer within 30 seconds, so hardware details "
                + "are missing. What the Java runtime knows is shown instead.", report.limitation());
        assertEquals("JVM-NAME", report.summary().computerName());
        assertTrue(report.section(SystemSection.Kind.RUNTIME).isPresent());
    }

    @Test
    void unreadableOutputIsALimitationNotAFailure() throws Exception {
        SystemReport report = module(() -> new SystemModule.CimSource.Result("WARNING: something {", ""))
                .systemInfo().report();
        assertFalse(report.complete());
        assertTrue(report.limitation().startsWith("Windows answered in an unexpected form"));
        SystemReport array = module(() -> new SystemModule.CimSource.Result("[1, 2]", "")).systemInfo().report();
        assertFalse(array.complete());
    }

    @Test
    void jvmFailureIsAServiceException() {
        SystemModule broken = SystemModule.of(() -> new SystemModule.CimSource.Result("{}", ""),
                () -> {
                    throw new IllegalStateException("boom");
                }, CLOCK, ZoneOffset.UTC, Optional::empty);
        SystemInfoException e = assertThrows(SystemInfoException.class, () -> broken.systemInfo().report());
        assertFalse(e.advice().isEmpty());
    }

    @Test
    void interruptionReachesTheCaller() {
        SystemModule waiting = module(() -> {
            throw new InterruptedException();
        });
        assertThrows(InterruptedException.class, () -> waiting.systemInfo().report());
    }

    @Test
    void everyReportRunsTheScriptAgain() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        SystemModule counting = module(() -> {
            runs.incrementAndGet();
            return new SystemModule.CimSource.Result("{}", "");
        });
        counting.systemInfo().report();
        counting.systemInfo().report();
        assertEquals(2, runs.get());
    }

    @Test
    void loadReadsTheWholeMachine() {
        SystemLoad load = module(() -> new SystemModule.CimSource.Result("{}", "")).systemInfo().load();
        assertTrue(load.memoryTotalBytes() > 0);
        assertTrue(load.memoryUsedBytes() > 0 && load.memoryUsedBytes() <= load.memoryTotalBytes());
        assertEquals(ReportAssemblerTest.NOW, load.at());
    }

    @Test
    void theScriptOnlyReadsAndTravelsEncoded() {
        List<String> command = CimScript.command();
        assertTrue(command.getFirst().toLowerCase().endsWith("\\system32\\windowspowershell\\v1.0\\powershell.exe"));
        assertEquals("-EncodedCommand", command.get(command.size() - 2));
        String decoded = new String(Base64.getDecoder().decode(command.getLast()), java.nio.charset.StandardCharsets.UTF_16LE);
        assertEquals(CimScript.SCRIPT, decoded);
        // Every command the script runs reads: no Set-, New-, Remove- (except the type-data reset),
        // Start-, Stop-, Invoke- or Out-File.
        for (String verb : List.of("Set-", "New-", "Start-", "Stop-", "Invoke-", "Out-File", "Restart-", "Enable-",
                "Disable-")) {
            assertFalse(CimScript.SCRIPT.contains(verb), verb + " in the system information script");
        }
        assertEquals(1, CimScript.SCRIPT.split("Remove-", -1).length - 1, "only Remove-TypeData System.Array");
        assertTrue(CimScript.SCRIPT.contains("Remove-TypeData System.Array"));
    }
}
