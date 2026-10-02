package com.terrascope.ui.kit;

import com.terrascope.dev.FxToolkit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IconsTest {

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
    }

    @Test
    void everyIconLiteralResolves() {
        FxToolkit.run(() -> {
            for (Icon icon : Icon.values()) {
                FontIcon node = Icons.of(icon);
                assertEquals(icon.literal(), node.getIconCode().getDescription(), icon.name());
            }
        });
    }

    @Test
    void literalsAreUniqueFeatherLiterals() {
        Set<String> seen = new HashSet<>();
        for (Icon icon : Icon.values()) {
            assertTrue(icon.literal().startsWith("fth-"), icon.name());
            assertTrue(seen.add(icon.literal()), "twice: " + icon.literal());
        }
    }

    @Test
    void sizedIconKeepsItsFont() {
        FxToolkit.run(() -> {
            FontIcon node = Icons.of(Icon.CHEVRON_DOWN, 16);
            assertEquals(Icon.CHEVRON_DOWN.literal(), node.getIconCode().getDescription());
            assertTrue(node.getStyle().contains("-fx-icon-size: 16"));
        });
    }

    @Test
    void everyGlyphBuildsAndEveryFamilyHasOne() {
        FxToolkit.run(() -> {
            for (Glyph glyph : Glyph.values()) {
                assertEquals(10, glyph.node().getPrefWidth());
                assertEquals(8, glyph.mark().getPrefWidth());
            }
            for (var family : com.terrascope.model.capture.ProtocolFamily.values()) {
                assertTrue(Glyph.family(family).getStyleClass().contains(Glyph.familyStyleClass(family)));
            }
        });
    }
}
