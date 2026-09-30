package com.terrascope.fx3d.kit;

import javafx.scene.image.Image;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;

import java.util.HashMap;
import java.util.Map;

/**
 * The material recipes of one scene. Materials are cached per colour, so a scene with six hundred
 * nodes shares a handful of them; the cache lives and dies with the scene.
 *
 * <p>Rules measured on the target machine: opacity in a diffuse <em>colour</em> does not blend
 * correctly, so opacity always travels in a texture; a colour that must ignore the lights is a
 * black material with the colour in its self-illumination map.
 */
public final class Materials {

    /** Number of opacity steps of a fade, not counting the fully transparent one. */
    public static final int FADE_STEPS = 12;

    private static final double SPECULAR_POWER = 24;

    private final Map<Color, PhongMaterial> lit = new HashMap<>();
    private final Map<Color, PhongMaterial> matte = new HashMap<>();
    private final Map<Color, PhongMaterial> unlit = new HashMap<>();
    private final Map<Color, PhongMaterial> selected = new HashMap<>();
    private final Map<Color, Fade> fades = new HashMap<>();
    private PhongMaterial hovered;

    /** Diffuse colour with the dim highlight that suits a light backdrop. */
    public PhongMaterial lit(Color colour) {
        return lit.computeIfAbsent(colour, c -> {
            PhongMaterial material = new PhongMaterial(c);
            material.setSpecularColor(ScenePalette.SPECULAR);
            material.setSpecularPower(SPECULAR_POWER);
            return material;
        });
    }

    /** Diffuse colour without a highlight. */
    public PhongMaterial matte(Color colour) {
        return matte.computeIfAbsent(colour, c -> {
            PhongMaterial material = new PhongMaterial(c);
            material.setSpecularColor(ScenePalette.NONE);
            return material;
        });
    }

    /** A colour that ignores the lights; its opacity, if any, blends correctly. */
    public PhongMaterial unlit(Color colour) {
        return unlit.computeIfAbsent(colour, Materials::newUnlit);
    }

    /** The material of a selected node: its own colour, emitting {@link ScenePalette#SELECTED_GLOW} of it. */
    public PhongMaterial selected(Color colour) {
        return selected.computeIfAbsent(colour, c -> {
            PhongMaterial material = new PhongMaterial(c);
            material.setSpecularColor(ScenePalette.SPECULAR);
            material.setSpecularPower(SPECULAR_POWER);
            material.setSelfIlluminationMap(solid(c.deriveColor(0, 1, ScenePalette.SELECTED_GLOW, 1)));
            return material;
        });
    }

    /** The material of the hover proxy. */
    public PhongMaterial hovered() {
        if (hovered == null) {
            hovered = new PhongMaterial(ScenePalette.ACCENT_MARK);
            hovered.setSpecularColor(ScenePalette.SPECULAR);
            hovered.setSpecularPower(SPECULAR_POWER);
            hovered.setSelfIlluminationMap(solid(ScenePalette.HOVER_GLOW));
        }
        return hovered;
    }

    /** The quantised fade of a colour from {@code fullAlpha} down to nothing. */
    public Fade fade(Color colour, double fullAlpha) {
        return fades.computeIfAbsent(ScenePalette.withAlpha(colour, fullAlpha), Fade::new);
    }

    /** A flat surface lit from above whose colour and opacity come from a texture. */
    public static PhongMaterial textured(Image texture) {
        PhongMaterial material = new PhongMaterial(Color.WHITE);
        material.setSpecularColor(ScenePalette.NONE);
        material.setDiffuseMap(texture);
        return material;
    }

    /** One material for many colours: the colours sit side by side in a strip, the mesh picks by texture coordinate. */
    public static PhongMaterial unlitStrip(Color... colours) {
        WritableImage strip = new WritableImage(colours.length, 1);
        for (int i = 0; i < colours.length; i++) {
            strip.getPixelWriter().setColor(i, 0, colours[i]);
        }
        PhongMaterial material = new PhongMaterial(ScenePalette.NONE);
        material.setSpecularColor(ScenePalette.NONE);
        material.setSelfIlluminationMap(strip);
        return material;
    }

    /** Opaque in the centre, transparent at the edge: the contact shadow under a node. */
    public static Image radialFalloff(int size, Color colour, double centreAlpha) {
        WritableImage image = new WritableImage(size, size);
        PixelWriter writer = image.getPixelWriter();
        double half = size / 2.0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double distance = Math.hypot(x + 0.5 - half, y + 0.5 - half) / half;
                double alpha = distance >= 1 ? 0 : centreAlpha * Math.pow(1 - distance, 1.6);
                writer.setColor(x, y, ScenePalette.withAlpha(colour, alpha));
            }
        }
        return image;
    }

    /** Transparent at u = 0, {@code fullAlpha} at u = 1, rising with the square: the radar sweep. */
    public static Image ramp(int width, Color colour, double fullAlpha) {
        WritableImage image = new WritableImage(width, 4);
        PixelWriter writer = image.getPixelWriter();
        for (int x = 0; x < width; x++) {
            double u = x / (double) (width - 1);
            Color pixel = ScenePalette.withAlpha(colour, fullAlpha * u * u);
            for (int y = 0; y < 4; y++) {
                writer.setColor(x, y, pixel);
            }
        }
        return image;
    }

    private static PhongMaterial newUnlit(Color colour) {
        PhongMaterial material = new PhongMaterial(ScenePalette.NONE);
        material.setSpecularColor(ScenePalette.NONE);
        if (colour.getOpacity() < 1) {
            material.setDiffuseMap(solid(Color.color(0, 0, 0, colour.getOpacity())));
        }
        material.setSelfIlluminationMap(solid(colour));
        return material;
    }

    private static Image solid(Color colour) {
        WritableImage image = new WritableImage(2, 2);
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) {
                image.getPixelWriter().setColor(x, y, colour);
            }
        }
        return image;
    }

    /**
     * A fade in {@link #FADE_STEPS} steps. Every opacity needs its own texture, so the steps are
     * made once and an animation picks the nearest one.
     */
    public static final class Fade {

        private final PhongMaterial[] steps = new PhongMaterial[FADE_STEPS + 1];

        private Fade(Color full) {
            for (int i = 0; i <= FADE_STEPS; i++) {
                double alpha = Math.min(0.999, full.getOpacity() * i / FADE_STEPS);
                steps[i] = newUnlit(ScenePalette.withAlpha(full, alpha));
            }
        }

        /** @param strength 1 = full opacity, 0 = invisible; values outside are clamped */
        public PhongMaterial at(double strength) {
            return steps[stepOf(strength)];
        }

        /** The step a strength falls on, 0..{@link #FADE_STEPS}. */
        public static int stepOf(double strength) {
            if (Double.isNaN(strength)) {
                return 0;
            }
            return (int) Math.round(Math.clamp(strength, 0.0, 1.0) * FADE_STEPS);
        }
    }
}
