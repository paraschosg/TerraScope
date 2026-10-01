package com.terrascope.fx3d.kit;

import javafx.application.ConditionalFeature;
import javafx.application.Platform;

/** How a scene draws itself. Decided once, when the scene is created. */
public enum RenderMode {

    /** Lit 3D in a sub scene. */
    SPATIAL,
    /** The view from above on a canvas, for computers without 3D. */
    FLAT,
    /** The view from above with dark hairlines, while a Windows contrast theme is active. */
    FLAT_HIGH_CONTRAST;

    /** System property that forces the 2D view when set to {@code true}. */
    public static final String FORCE_FLAT_PROPERTY = "terrascope.fx3d.force2d";

    private static final String CONTRAST_THEME_KEY = "Windows.SPI.HighContrast";

    public boolean flat() {
        return this != SPATIAL;
    }

    /** The mode for a scene created now on this computer. Call on the JavaFX thread. */
    public static RenderMode detect() {
        boolean contrastTheme = Platform.getPreferences().getBoolean(CONTRAST_THEME_KEY).orElse(false);
        return choose(
                Boolean.getBoolean(FORCE_FLAT_PROPERTY),
                Platform.isSupported(ConditionalFeature.SCENE3D),
                contrastTheme);
    }

    /** The rule behind {@link #detect}. */
    public static RenderMode choose(boolean flatForced, boolean spatialSupported, boolean contrastTheme) {
        if (contrastTheme) {
            return FLAT_HIGH_CONTRAST;
        }
        return flatForced || !spatialSupported ? FLAT : SPATIAL;
    }
}
