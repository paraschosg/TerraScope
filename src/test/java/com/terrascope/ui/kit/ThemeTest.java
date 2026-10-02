package com.terrascope.ui.kit;

import com.terrascope.dev.FxToolkit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThemeTest {

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
    }

    @Test
    void theFourFamiliesResolveOnThisComputer() {
        assertEquals(java.util.List.of(), FxToolkit.call(Theme::missingFonts),
                "DESIGN D1 fonts must be installed (Windows 10/11 ship them)");
    }

    @Test
    void stylesheetIsOnTheClasspath() {
        assertTrue(Theme.stylesheet().endsWith("theme.css"));
    }

    @Test
    void segmentedControlAlwaysKeepsOneSelected() {
        FxToolkit.run(() -> {
            var control = new SegmentedControl<>(java.util.List.of("A", "B", "C"), s -> s, "B");
            assertEquals("B", control.getValue());
            control.segments().get(1).setSelected(false);
            assertEquals("B", control.getValue());
            assertTrue(control.segments().get(1).isSelected());
            control.setValue("C");
            assertTrue(control.segments().get(2).isSelected());
            control.setValue("not there");
            assertEquals("C", control.getValue());
        });
    }

    @Test
    void switchSaysOnAndOff() {
        FxToolkit.run(() -> {
            Switch toggle = new Switch(false);
            assertEquals("Off", toggle.getText());
            toggle.setSelected(true);
            assertEquals("On", toggle.getText());
        });
    }

    @Test
    void formFieldShowsAndClearsAnError() {
        FxToolkit.run(() -> {
            var field = new FormField("Target", new javafx.scene.control.TextField());
            field.setHelp("A network, a range or an address.");
            field.showError("\"192.168.1.300\" is not an address. Each part must be 0 to 255.");
            assertTrue(field.invalid());
            field.clearState();
            assertTrue(!field.invalid());
        });
    }
}
