package com.terrascope.system;

import com.terrascope.core.AppPaths;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real module on this computer (PowerShell and WMI, several seconds). Opt in with {@code -Dterrascope.it=true}. */
@EnabledIfSystemProperty(named = "terrascope.it", matches = "true")
class SystemLiveTest {

    @TempDir
    Path home;

    @Test
    void thisComputerAnswers() throws Exception {
        SystemReport report = SystemModule.create(new AppPaths(home)).systemInfo().report();
        assertTrue(report.complete(), report.limitation());
        assertFalse(report.summary().computerName().isEmpty());
        assertFalse(report.summary().operatingSystem().isEmpty());
        assertTrue(report.summary().memoryTotalBytes() > 0);
        assertTrue(report.summary().logicalProcessors() > 0);
        assertFalse(report.summary().disks().isEmpty());
        assertTrue(report.section(SystemSection.Kind.PROCESSOR).isPresent());
        assertTrue(report.section(SystemSection.Kind.NETWORK).isPresent());
    }
}
