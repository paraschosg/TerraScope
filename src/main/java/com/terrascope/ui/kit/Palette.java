package com.terrascope.ui.kit;

import com.terrascope.model.capture.ProtocolFamily;
import javafx.scene.paint.Color;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The colours of DESIGN §B as Java constants, for the places CSS cannot reach: {@code Canvas}
 * drawing (2D fallbacks, generated window icons, charts drawn by hand) and the terminal's colour
 * table (§B7). Everything that can be styled by CSS uses the {@code -ts-*} tokens of
 * {@code theme.css} instead. 3D materials live in {@code fx3d.kit.ScenePalette}, not here.
 *
 * <p>{@link #TOKENS} maps every constant that also exists in {@code theme.css} to its token name; a
 * unit test asserts that both files agree. Immutable; usable from any thread.
 */
public final class Palette {

    // B1. Neutral ramp ----------------------------------------------------------------------------
    public static final Color N0 = Color.web("#FFFFFF");
    public static final Color N25 = Color.web("#FBFAF8");
    public static final Color N50 = Color.web("#F6F4F0");
    public static final Color N100 = Color.web("#EEEBE5");
    public static final Color N200 = Color.web("#E2DED6");
    public static final Color N300 = Color.web("#CFC9BE");
    public static final Color N400 = Color.web("#ABA59B");
    public static final Color N500 = Color.web("#8C867C");
    public static final Color N600 = Color.web("#6A655D");
    public static final Color N700 = Color.web("#524E47");
    public static final Color N800 = Color.web("#38352F");
    public static final Color N900 = Color.web("#211F1B");

    // B2. Roles and accent ------------------------------------------------------------------------
    public static final Color BG = N25;
    public static final Color SURFACE = N0;
    public static final Color SUNKEN = N50;
    public static final Color BORDER = N200;
    public static final Color TEXT = N900;
    public static final Color TEXT_SECONDARY = N600;
    public static final Color ACCENT = Color.web("#A04A2C");
    public static final Color ACCENT_HOVER = Color.web("#843C23");
    public static final Color ACCENT_PRESSED = Color.web("#652E1B");
    public static final Color ACCENT_MARK = Color.web("#B85C3A");
    public static final Color ACCENT_SUBTLE = Color.web("#FBF1EC");
    public static final Color ACCENT_MUTED = Color.web("#F6E0D6");
    public static final Color ACCENT_BORDER = Color.web("#ECC3B1");
    public static final Color FOCUS = Color.web("#36566F");

    // B3. Semantic --------------------------------------------------------------------------------
    public static final Color SUCCESS = Color.web("#4E6A35");
    public static final Color SUCCESS_BG = Color.web("#EEF2E6");
    public static final Color SUCCESS_BORDER = Color.web("#B9C7A4");
    public static final Color WARNING = Color.web("#7D5A0E");
    public static final Color WARNING_BG = Color.web("#FAF1DA");
    public static final Color WARNING_BORDER = Color.web("#E0C681");
    public static final Color DANGER = Color.web("#7A1F2E");
    public static final Color DANGER_BG = Color.web("#F8E6E6");
    public static final Color DANGER_BORDER = Color.web("#E0AEB3");
    public static final Color INFO = Color.web("#36566F");
    public static final Color INFO_BG = Color.web("#EAF0F3");
    public static final Color INFO_BORDER = Color.web("#B4C3CD");

    // B4. Port states -----------------------------------------------------------------------------
    public static final Color PORT_OPEN = Color.web("#4E6A35");
    public static final Color PORT_FILTERED = Color.web("#A07A18");
    public static final Color PORT_CLOSED = Color.web("#6A655D");

    // B5. Categorical data colours (protocol families) --------------------------------------------
    public static final Color VIZ_1 = Color.web("#A85A38");
    public static final Color VIZ_2 = Color.web("#5C85A3");
    public static final Color VIZ_3 = Color.web("#35221D");
    public static final Color VIZ_4 = Color.web("#243C4C");
    public static final Color VIZ_5 = Color.web("#1F6B69");
    public static final Color VIZ_6 = Color.web("#414918");
    public static final Color VIZ_7 = Color.web("#AD851F");
    public static final Color VIZ_8 = Color.web("#8C867C");

    /**
     * The "in" series of a two-series line chart (disk read, network received), with {@link #VIZ_1}
     * for "out". VIZ_2 is too grey for a line on white (chroma 0.065); this is the nearest step of
     * its hue that passes the chart-palette checks (lightness, chroma, colour-blind and normal-vision
     * separation from VIZ_1, contrast on the surface).
     */
    public static final Color CHART_IN = Color.web("#3D7BB0");

    /** The categorical colours in assignment order; the last one is always "Other". */
    public static final List<Color> CATEGORICAL = List.of(VIZ_1, VIZ_2, VIZ_3, VIZ_4, VIZ_5, VIZ_6, VIZ_7, VIZ_8);

    // B6. Packet-row tints ------------------------------------------------------------------------
    public static final Color PROTO_TCP_BG = Color.web("#FFFFFF");
    public static final Color PROTO_SECURE_BG = Color.web("#F3F7E1");
    public static final Color PROTO_OTHER_BG = Color.web("#F6F4F0");
    public static final Color PROTO_NAMES_BG = Color.web("#FAF2D9");
    public static final Color PROTO_CONTROL_BG = Color.web("#DFF4F2");
    public static final Color PROTO_UDP_BG = Color.web("#E6F0F8");
    public static final Color PROTO_WEB_BG = Color.web("#FBE9E0");
    public static final Color PROTO_LINK_BG = Color.web("#EFE8DF");
    public static final Color PROTO_PROBLEM_BG = Color.web("#F0BDBD");
    public static final Color PROTO_PROBLEM_FG = Color.web("#5C1622");

    // B7. Terminal --------------------------------------------------------------------------------
    public static final Color TERMINAL_BACKGROUND = N0;

    // Map ------------------------------------------------------------------------------------------
    /** The gateway and group hubs on the map: the diffuse colour of the 3D gateway (DESIGN §G). */
    public static final Color GATEWAY = Color.web("#5B4636");
    public static final Color TERMINAL_TEXT = N800;
    public static final Color TERMINAL_CURSOR = ACCENT_MARK;
    public static final Color TERMINAL_SELECTION = ACCENT_MUTED;
    public static final Color TERMINAL_SELECTION_TEXT = N900;
    public static final Color TERMINAL_SEARCH_HIT = Color.web("#E0C681");
    public static final Color TERMINAL_SEARCH_HIT_TEXT = N900;

    /** The 16 ANSI text colours (0-7 normal, 8-15 bright); all dark enough for white. */
    public static final List<Color> TERMINAL_TEXT_COLORS = List.of(
            Color.web("#211F1B"), Color.web("#9A2F2A"), Color.web("#4E6A35"), Color.web("#7D5A0E"),
            Color.web("#36566F"), Color.web("#7B4B66"), Color.web("#1F6F6D"), Color.web("#524E47"),
            Color.web("#6A655D"), Color.web("#B23A2E"), Color.web("#547233"), Color.web("#87620F"),
            Color.web("#426C88"), Color.web("#8E5577"), Color.web("#217371"), Color.web("#211F1B"));

    /** The 16 ANSI cell background colours; 8-15 repeat 0-7. */
    public static final List<Color> TERMINAL_BACKGROUND_COLORS = List.of(
            Color.web("#EEEBE5"), Color.web("#F8E6E6"), Color.web("#EEF2E6"), Color.web("#FAF1DA"),
            Color.web("#EAF0F3"), Color.web("#F3E9EF"), Color.web("#E6F4F3"), Color.web("#FFFFFF"),
            Color.web("#EEEBE5"), Color.web("#F8E6E6"), Color.web("#EEF2E6"), Color.web("#FAF1DA"),
            Color.web("#EAF0F3"), Color.web("#F3E9EF"), Color.web("#E6F4F3"), Color.web("#FFFFFF"));

    /** Token name in {@code theme.css} for every constant above that has one. */
    public static final Map<String, Color> TOKENS = tokens();

    private Palette() {
    }

    /** Ink of a Wi-Fi band: viz-1, viz-2 and viz-5 (channel chart, signal map). */
    public static Color ink(com.terrascope.model.wifi.WifiBand band) {
        return switch (band) {
            case GHZ_2_4 -> VIZ_1;
            case GHZ_5 -> VIZ_2;
            case GHZ_6 -> VIZ_5;
        };
    }

    /** Ink of a protocol family (B5): bars, glyphs, traffic pulses in 2D. */
    public static Color ink(ProtocolFamily family) {
        return switch (family) {
            case WEB -> VIZ_1;
            case UDP -> VIZ_2;
            case LINK -> VIZ_3;
            case TCP -> VIZ_4;
            case CONTROL -> VIZ_5;
            case SECURE -> VIZ_6;
            case NAMES -> VIZ_7;
            case OTHER -> VIZ_8;
        };
    }

    /** Packet-row tint of a protocol family (B6). */
    public static Color rowTint(ProtocolFamily family) {
        return switch (family) {
            case WEB -> PROTO_WEB_BG;
            case UDP -> PROTO_UDP_BG;
            case LINK -> PROTO_LINK_BG;
            case TCP -> PROTO_TCP_BG;
            case CONTROL -> PROTO_CONTROL_BG;
            case SECURE -> PROTO_SECURE_BG;
            case NAMES -> PROTO_NAMES_BG;
            case OTHER -> PROTO_OTHER_BG;
        };
    }

    /** {@code #RRGGBB} of an opaque colour, e.g. for a library that takes colour strings. */
    public static String hex(Color color) {
        return String.format("#%02X%02X%02X",
                Math.round(color.getRed() * 255), Math.round(color.getGreen() * 255), Math.round(color.getBlue() * 255));
    }

    private static Map<String, Color> tokens() {
        Map<String, Color> map = new LinkedHashMap<>();
        map.put("-ts-n0", N0);
        map.put("-ts-n25", N25);
        map.put("-ts-n50", N50);
        map.put("-ts-n100", N100);
        map.put("-ts-n200", N200);
        map.put("-ts-n300", N300);
        map.put("-ts-n400", N400);
        map.put("-ts-n500", N500);
        map.put("-ts-n600", N600);
        map.put("-ts-n700", N700);
        map.put("-ts-n800", N800);
        map.put("-ts-n900", N900);
        map.put("-ts-bg", BG);
        map.put("-ts-surface", SURFACE);
        map.put("-ts-sunken", SUNKEN);
        map.put("-ts-border", BORDER);
        map.put("-ts-text", TEXT);
        map.put("-ts-text-secondary", TEXT_SECONDARY);
        map.put("-ts-accent", ACCENT);
        map.put("-ts-accent-hover", ACCENT_HOVER);
        map.put("-ts-accent-pressed", ACCENT_PRESSED);
        map.put("-ts-accent-mark", ACCENT_MARK);
        map.put("-ts-accent-subtle", ACCENT_SUBTLE);
        map.put("-ts-accent-muted", ACCENT_MUTED);
        map.put("-ts-accent-border", ACCENT_BORDER);
        map.put("-ts-focus", FOCUS);
        map.put("-ts-success", SUCCESS);
        map.put("-ts-success-bg", SUCCESS_BG);
        map.put("-ts-success-border", SUCCESS_BORDER);
        map.put("-ts-warning", WARNING);
        map.put("-ts-warning-bg", WARNING_BG);
        map.put("-ts-warning-border", WARNING_BORDER);
        map.put("-ts-danger", DANGER);
        map.put("-ts-danger-bg", DANGER_BG);
        map.put("-ts-danger-border", DANGER_BORDER);
        map.put("-ts-info", INFO);
        map.put("-ts-info-bg", INFO_BG);
        map.put("-ts-info-border", INFO_BORDER);
        map.put("-ts-port-open", PORT_OPEN);
        map.put("-ts-port-filtered", PORT_FILTERED);
        map.put("-ts-port-closed", PORT_CLOSED);
        map.put("-ts-viz-1", VIZ_1);
        map.put("-ts-viz-2", VIZ_2);
        map.put("-ts-viz-3", VIZ_3);
        map.put("-ts-viz-4", VIZ_4);
        map.put("-ts-viz-5", VIZ_5);
        map.put("-ts-viz-6", VIZ_6);
        map.put("-ts-viz-7", VIZ_7);
        map.put("-ts-viz-8", VIZ_8);
        map.put("-ts-proto-tcp-bg", PROTO_TCP_BG);
        map.put("-ts-proto-secure-bg", PROTO_SECURE_BG);
        map.put("-ts-proto-other-bg", PROTO_OTHER_BG);
        map.put("-ts-proto-names-bg", PROTO_NAMES_BG);
        map.put("-ts-proto-control-bg", PROTO_CONTROL_BG);
        map.put("-ts-proto-udp-bg", PROTO_UDP_BG);
        map.put("-ts-proto-web-bg", PROTO_WEB_BG);
        map.put("-ts-proto-link-bg", PROTO_LINK_BG);
        map.put("-ts-proto-problem-bg", PROTO_PROBLEM_BG);
        map.put("-ts-proto-problem-fg", PROTO_PROBLEM_FG);
        map.put("-ts-term-bg", TERMINAL_BACKGROUND);
        map.put("-ts-gateway", GATEWAY);
        return Map.copyOf(map);
    }
}
