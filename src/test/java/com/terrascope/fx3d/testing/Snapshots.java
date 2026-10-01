package com.terrascope.fx3d.testing;

import javafx.geometry.Rectangle2D;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.transform.Transform;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Renders a node tree to an image without showing a window (.spikes/fx3d FINDINGS, recipe of
 * the snapshot harness). Every method runs on the JavaFX thread.
 */
public final class Snapshots {

    private Snapshots() {
    }

    /** Puts the root into a window-less scene of this size and lays it out twice. */
    public static Scene prepare(Parent root, int width, int height, Color fill) {
        Scene scene = root.getScene();
        if (scene == null) {
            scene = new Scene(root, width, height, fill);
        }
        root.resize(width, height);
        for (int pass = 0; pass < 2; pass++) {
            root.applyCss();
            root.layout();
        }
        return scene;
    }

    /** Renders a prepared root; {@code scale} 2 renders twice the pixels in each direction. */
    public static WritableImage render(Parent root, int width, int height, double scale, Color fill) {
        SnapshotParameters parameters = new SnapshotParameters();
        parameters.setFill(fill);
        if (scale != 1) {
            parameters.setTransform(Transform.scale(scale, scale));
        }
        int pixelsWide = (int) Math.ceil(width * scale);
        int pixelsHigh = (int) Math.ceil(height * scale);
        parameters.setViewport(new Rectangle2D(0, 0, pixelsWide, pixelsHigh));
        return root.snapshot(parameters, new WritableImage(pixelsWide, pixelsHigh));
    }

    public static void writePng(Image image, Path file) throws IOException {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        int[] argb = pixels(image);
        BufferedImage buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        buffered.setRGB(0, 0, width, height, argb, 0, width);
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        if (!ImageIO.write(buffered, "png", file.toFile())) {
            throw new IOException("No PNG writer");
        }
    }

    public static int[] pixels(Image image) {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        int[] argb = new int[width * height];
        image.getPixelReader().getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), argb, 0, width);
        return argb;
    }

    /** Share of pixels that differ from the top left one: 0 for an empty picture. */
    public static double inkShare(Image image) {
        int[] argb = pixels(image);
        long ink = 0;
        for (int pixel : argb) {
            if (pixel != argb[0]) {
                ink++;
            }
        }
        return ink / (double) argb.length;
    }
}
