package com.terrascope.ui.kit;

import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.text.Font;

import java.lang.System.Logger.Level;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Loads {@code theme.css} and knows the four font families of DESIGN §D1.
 *
 * <p>Weight is chosen by family name: {@code Font.font("Segoe UI", FontWeight.SEMI_BOLD)} silently
 * falls back to regular Segoe UI, so code that builds fonts uses {@link #SEMIBOLD} and friends.
 * Thread-safe; {@link #apply} belongs on the JavaFX thread like any scene change.
 */
public final class Theme {

    public static final String REGULAR = "Segoe UI";
    public static final String SEMIBOLD = "Segoe UI Semibold";
    public static final String SEMILIGHT = "Segoe UI Semilight";
    public static final String MONO = "Consolas";

    /** The families the theme addresses by name. */
    public static final List<String> FAMILIES = List.of(REGULAR, SEMIBOLD, SEMILIGHT, MONO);

    private static final System.Logger LOG = System.getLogger(Theme.class.getName());
    private static final AtomicBoolean FONTS_CHECKED = new AtomicBoolean();

    private Theme() {
    }

    /** External form of {@code theme.css}, for {@code getStylesheets()}. */
    public static String stylesheet() {
        URL url = Objects.requireNonNull(Theme.class.getResource("theme.css"), "theme.css is missing");
        return url.toExternalForm();
    }

    /** Adds the theme on top of Modena (once) and checks the fonts the first time. */
    public static void apply(Scene scene) {
        String sheet = stylesheet();
        if (!scene.getStylesheets().contains(sheet)) {
            scene.getStylesheets().add(sheet);
        }
        verifyFontsOnce();
    }

    /** For a node that is shown outside the main scene's stylesheets (e.g. a popup root). */
    public static void apply(Parent root) {
        String sheet = stylesheet();
        if (!root.getStylesheets().contains(sheet)) {
            root.getStylesheets().add(sheet);
        }
    }

    /** Families of {@link #FAMILIES} that do not resolve on this computer; empty when all do. */
    public static List<String> missingFonts() {
        List<String> missing = new ArrayList<>();
        for (String family : FAMILIES) {
            if (!family.equalsIgnoreCase(Font.font(family, 13).getFamily())) {
                missing.add(family);
            }
        }
        return List.copyOf(missing);
    }

    /** Logs a warning naming every missing family, at most once per run. */
    public static void verifyFontsOnce() {
        if (FONTS_CHECKED.compareAndSet(false, true)) {
            List<String> missing = missingFonts();
            if (!missing.isEmpty()) {
                LOG.log(Level.WARNING, "Fonts not installed, the theme falls back to the system font: " + missing);
            }
        }
    }

    /** Consolas at {@code size} px, for measuring mono columns. */
    public static Font mono(double size) {
        return Font.font(MONO, size);
    }
}
