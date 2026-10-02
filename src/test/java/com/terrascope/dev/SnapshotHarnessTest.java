package com.terrascope.dev;

import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotHarnessTest {

    @TempDir
    Path out;

    @Test
    void aGoodShotIsWrittenAtTheRequestedScale() throws Exception {
        var entry = new Shots.Entry("test-empty", 400, 300,
                c -> new EmptyState(Icon.CROSSHAIR, "Ready to scan", "Start the scan to see which devices answer."), "test");
        SnapshotHarness.Result result = SnapshotHarness.shoot(entry, 2, out);
        assertTrue(result.ok(), result.line());
        assertTrue(Files.size(out.resolve("test-empty@2x.png")) > 1000);
        assertEquals(800, result.stats().width());
        assertEquals(600, result.stats().height());
    }

    @Test
    void aThrowingShotFailsWithoutStoppingTheHarness() {
        var entry = new Shots.Entry("test-throws", 200, 100, c -> {
            throw new IllegalStateException("supplier broke");
        }, "test");
        SnapshotHarness.Result result = SnapshotHarness.shoot(entry, 1, out);
        assertFalse(result.ok());
        assertNotNull(result.failure());
        assertTrue(result.line().startsWith("FAIL"));
        var prepareThrows = new Shots.Entry("test-prepare-throws", 200, 100, new Shot() {
            @Override
            public javafx.scene.Node build(ShotContext context) {
                return new Region();
            }

            @Override
            public void prepare(ShotContext context) {
                throw new IllegalStateException("prepare broke");
            }
        }, "test");
        assertFalse(SnapshotHarness.shoot(prepareThrows, 1, out).ok());
        var nothing = new Shots.Entry("test-null", 200, 100, c -> null, "test");
        assertFalse(SnapshotHarness.shoot(nothing, 1, out).ok());
    }

    @Test
    void aBlankShotIsReportedAsBlank() {
        var entry = new Shots.Entry("test-blank", 300, 200, c -> new Region(), "test");
        SnapshotHarness.Result result = SnapshotHarness.shoot(entry, 1, out);
        assertFalse(result.ok());
        assertTrue(result.stats().blank());
        assertTrue(result.line().startsWith("BLANK"));
    }

    @Test
    void theShellShotRendersWithTheSampleUser() {
        var entry = new Shots.Entry("test-shell", 1100, 700, c -> c.shell(ViewIds.HISTORY).node(), "test");
        SnapshotHarness.Result result = SnapshotHarness.shoot(entry, 1, out);
        assertTrue(result.ok(), result.line());
    }

    @Test
    void registryHasTheBuiltInShotsAndRejectsBadNames() {
        List<String> names = Shots.all().stream().map(Shots.Entry::name).toList();
        assertTrue(names.containsAll(List.of("kit-buttons", "shell-dashboard", "shell-account", "shell-collapsed",
                "signin", "dialog", "toasts")), names.toString());
        assertTrue(Shots.select("kit").size() >= 5);
        assertEquals(1, Shots.select("dialog").size());
        assertTrue(Shots.select("nothing-like-this").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Shots.register("Bad Name", 100, 100, Region::new));
        assertThrows(IllegalArgumentException.class, () -> Shots.register("dialog", 100, 100, Region::new));
        assertTrue(Shots.problems().isEmpty(), Shots.problems().toString());
        assertEquals("kit-buttons@1.5x.png", SnapshotHarness.fileName("kit-buttons", 1.5));
    }
}
