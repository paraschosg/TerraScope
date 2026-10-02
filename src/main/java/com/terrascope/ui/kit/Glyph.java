package com.terrascope.ui.kit;

import com.terrascope.model.capture.ProtocolFamily;
import javafx.scene.AccessibleRole;
import javafx.scene.layout.Region;

import java.util.Locale;

/**
 * The shapes of DESIGN §B5, drawn as {@code -fx-shape} on a {@code ts-glyph} region so that CSS
 * sets their colour ({@code -fx-background-color}). 10 px for protocol glyphs, 8 px for state
 * marks. Shapes whose outline does not reach the 10 x 10 box carry two invisible specks in its
 * corners so that scaling keeps their proportions. Create nodes on the JavaFX thread.
 */
public enum Glyph {
    SQUARE("M0 0H10V10H0Z"),
    HOLLOW_SQUARE("M0 0H10V10H0Z M2 2V8H8V2Z"),
    HALF_SQUARE("M0 0H10V10H0Z M5 2V8H8V2Z"),
    DISC("M5 0A5 5 0 1 1 5 10A5 5 0 1 1 5 0Z"),
    RING("M5 0A5 5 0 1 1 5 10A5 5 0 1 1 5 0Z M5 2A3 3 0 1 0 5 8A3 3 0 1 0 5 2Z"),
    HALF_DISC("M5 0A5 5 0 1 1 5 10A5 5 0 1 1 5 0Z M5 1.5V8.5A3.5 3.5 0 0 0 5 1.5Z"),
    DIAMOND("M5 0L10 5L5 10L0 5Z"),
    PLUS("M3.5 0H6.5V3.5H10V6.5H6.5V10H3.5V6.5H0V3.5H3.5Z"),
    DASH(boxed("M0 3.5H10V6.5H0Z")),
    TRIANGLE(boxed("M5 0.5L10 9.5H0Z")),
    /** "Changed" in a diff; DESIGN writes it as {@code ~}. */
    TILDE(boxed("M0 6.4C1.1 3.9 2.7 3.3 4.4 4.3L5.9 5.2C6.9 5.8 7.7 5.6 8.6 3.9L10 4.9C8.9 7.4 7.3 8 5.6 7L4.1 6.1C3.1 5.5 2.3 5.7 1.4 7.4Z"));

    private final String path;

    Glyph(String path) {
        this.path = path;
    }

    /** SVG path in a 10 x 10 box. */
    public String path() {
        return path;
    }

    /** A 10 px glyph; colour it with a style class such as {@code ts-family-web} or {@code ts-tone-success}. */
    public Region node() {
        return node(10, false);
    }

    /** An 8 px state mark (style class {@code ts-mark}). */
    public Region mark() {
        return node(8, true);
    }

    private Region node(double size, boolean mark) {
        Region region = new Region();
        region.getStyleClass().add("ts-glyph");
        if (mark) {
            region.getStyleClass().add("ts-mark");
        }
        region.setStyle("-fx-shape: \"" + path + "\";");
        region.setMinSize(size, size);
        region.setPrefSize(size, size);
        region.setMaxSize(size, size);
        region.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        region.setFocusTraversable(false);
        return region;
    }

    /** The glyph of a protocol family (DESIGN §B6). */
    public static Glyph of(ProtocolFamily family) {
        return switch (family) {
            case TCP -> SQUARE;
            case SECURE -> HALF_SQUARE;
            case OTHER -> DASH;
            case NAMES -> RING;
            case CONTROL -> PLUS;
            case UDP -> DISC;
            case WEB -> HOLLOW_SQUARE;
            case LINK -> DIAMOND;
        };
    }

    /** A 10 px glyph in the family's ink, with the family name as accessible text. */
    public static Region family(ProtocolFamily family) {
        Region region = of(family).node();
        region.getStyleClass().add(familyStyleClass(family));
        region.setAccessibleText(family.label());
        return region;
    }

    /** {@code ts-family-web} and so on; also used by row factories. */
    public static String familyStyleClass(ProtocolFamily family) {
        return "ts-family-" + family.name().toLowerCase(Locale.ROOT);
    }

    /** The packet-row pseudo-class name of a family, {@code proto-web} and so on (DESIGN §E). */
    public static String rowPseudoClass(ProtocolFamily family) {
        return "proto-" + family.name().toLowerCase(Locale.ROOT);
    }

    private static String boxed(String path) {
        return path + " M0 0H0.001V0.001H0Z M9.999 9.999H10V10H9.999Z";
    }
}
