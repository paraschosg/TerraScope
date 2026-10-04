package com.terrascope.ui.kit;

import javafx.scene.paint.Color;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaletteTest {

    private static final Pattern DECLARATION = Pattern.compile("(-ts-[a-z0-9-]+)\\s*:\\s*([^;]+);");
    private static final Pattern HEX = Pattern.compile("#[0-9A-Fa-f]{3,8}\\b");

    @Test
    void everyPaletteTokenAgreesWithThemeCss() throws IOException {
        Map<String, String> tokens = rootTokens(css());
        for (Map.Entry<String, Color> entry : Palette.TOKENS.entrySet()) {
            String value = resolve(tokens, entry.getKey());
            assertNotNull(value, entry.getKey() + " is not defined in theme.css");
            assertEquals(Palette.hex(entry.getValue()), Palette.hex(Color.web(value)),
                    entry.getKey() + " differs between Palette and theme.css");
        }
    }

    @Test
    void theGatewayMarkMatchesTheGatewayIn3d() throws IOException {
        assertEquals(Palette.hex(com.terrascope.fx3d.kit.ScenePalette.GATEWAY), Palette.hex(Palette.GATEWAY));
        assertEquals("#5B4636", resolve(rootTokens(css()), "-ts-gateway").toUpperCase(java.util.Locale.ROOT));
    }

    @Test
    void noRawHexOutsideTheTokenBlock() throws IOException {
        String css = stripComments(css());
        int start = css.indexOf(".root {");
        int end = css.indexOf('}', start);
        String outside = css.substring(0, start) + css.substring(end + 1);
        Matcher hex = HEX.matcher(outside);
        assertFalse(hex.find(), () -> "raw hex outside .root: " + hex.group());
    }

    @Test
    void terminalTablesHaveSixteenColours() {
        assertEquals(16, Palette.TERMINAL_TEXT_COLORS.size());
        assertEquals(16, Palette.TERMINAL_BACKGROUND_COLORS.size());
        assertEquals(8, Palette.CATEGORICAL.size());
        assertEquals(Palette.VIZ_8, Palette.CATEGORICAL.getLast());
    }

    @Test
    void themeTokenBlockMatchesTheDesignTokenCount() throws IOException {
        Map<String, String> tokens = rootTokens(css());
        assertTrue(tokens.size() >= 80, "token block looks incomplete: " + tokens.size());
        assertTrue(tokens.containsKey("-ts-focus-gap"));
        assertTrue(tokens.containsKey("-ts-row-veil"));
    }

    private static String css() throws IOException {
        try (InputStream in = Theme.class.getResourceAsStream("theme.css")) {
            assertNotNull(in, "theme.css is missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> rootTokens(String css) {
        String text = stripComments(css);
        int start = text.indexOf(".root {");
        int end = text.indexOf('}', start);
        Map<String, String> tokens = new HashMap<>();
        Matcher m = DECLARATION.matcher(text.substring(start, end));
        while (m.find()) {
            tokens.put(m.group(1), m.group(2).trim());
        }
        return tokens;
    }

    private static String resolve(Map<String, String> tokens, String name) {
        String value = tokens.get(name);
        for (int i = 0; value != null && value.startsWith("-ts-") && i < 10; i++) {
            value = tokens.get(value);
        }
        return value;
    }

    private static String stripComments(String css) {
        return css.replaceAll("(?s)/\\*.*?\\*/", "");
    }
}
