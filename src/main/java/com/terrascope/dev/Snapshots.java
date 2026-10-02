package com.terrascope.dev;

import com.terrascope.fx3d.kit.SubScenePane;
import com.terrascope.ui.kit.Theme;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.SubScene;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Paint;
import javafx.scene.transform.Transform;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Renders a node tree to an image without a window, and writes PNGs with {@code java.desktop}
 * only. The traps it avoids (see .spikes/fx3d/FINDINGS.md): a scene without a window never sizes
 * its root, some skins need a second CSS and layout pass, and 3D must be super-sampled by its
 * {@link SubScenePane} instead of scaled by the snapshot transform. Render methods belong on the
 * JavaFX thread.
 */
public final class Snapshots {

    private Snapshots() {
    }

    /** Puts {@code root} in a window-less scene with the theme, sizes it and lays it out twice. */
    public static Scene prepare(Parent root, int width, int height, Paint fill) {
        Scene scene = root.getScene();
        if (scene == null) {
            scene = new Scene(root, width, height, fill);
        }
        String sheet = Theme.stylesheet();
        if (!scene.getStylesheets().contains(sheet)) {
            scene.getStylesheets().add(sheet);
        }
        layout(root, width, height);
        return scene;
    }

    /** Sizes the root and runs CSS and layout twice. */
    public static void layout(Parent root, int width, int height) {
        root.resize(width, height);
        for (int i = 0; i < 2; i++) {
            root.applyCss();
            root.layout();
        }
    }

    /** Renders at {@code scale} (2 = twice the pixels); 3D panes render at the same scale. */
    public static WritableImage render(Parent root, int width, int height, double scale, Paint fill) {
        for (SubScenePane pane : find(root, SubScenePane.class)) {
            pane.setRenderScale(scale);
        }
        layout(root, width, height);
        SnapshotParameters parameters = new SnapshotParameters();
        parameters.setFill(fill);
        if (scale != 1.0) {
            parameters.setTransform(Transform.scale(scale, scale));
        }
        int w = (int) Math.ceil(width * scale);
        int h = (int) Math.ceil(height * scale);
        parameters.setViewport(new Rectangle2D(0, 0, w, h));
        return root.snapshot(parameters, new WritableImage(w, h));
    }

    /** PNG through {@code PixelReader} → {@code BufferedImage} → {@code ImageIO}. Any thread. */
    public static void writePng(Image image, Path file) throws IOException {
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        int[] argb = pixels(image);
        boolean opaque = true;
        for (int v : argb) {
            if ((v >>> 24) != 0xFF) {
                opaque = false;
                break;
            }
        }
        BufferedImage out = new BufferedImage(w, h, opaque ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, w, h, argb, 0, w);
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        if (!ImageIO.write(out, "png", file.toFile())) {
            throw new IOException("No PNG writer available");
        }
    }

    /**
     * Writes the region x, y, w, h (logical pixels) of a rendered PNG, magnified by {@code zoom}
     * with nearest-neighbour, next to it as {@code <name>-crop.png}; for looking at hairlines and
     * focus rings. Any thread.
     */
    public static Path crop(Path png, double scale, int x, int y, int w, int h, int zoom) throws IOException {
        BufferedImage source = ImageIO.read(png.toFile());
        int sx = (int) Math.round(x * scale);
        int sy = (int) Math.round(y * scale);
        int sw = Math.min((int) Math.round(w * scale), source.getWidth() - sx);
        int sh = Math.min((int) Math.round(h * scale), source.getHeight() - sy);
        BufferedImage out = new BufferedImage(sw * zoom, sh * zoom, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < sh * zoom; j++) {
            for (int i = 0; i < sw * zoom; i++) {
                out.setRGB(i, j, source.getRGB(sx + i / zoom, sy + j / zoom));
            }
        }
        String name = png.getFileName().toString().replace(".png", "-crop.png");
        Path file = png.resolveSibling(name);
        ImageIO.write(out, "png", file.toFile());
        return file;
    }

    /**
     * Cheap numbers to tell a real picture from a blank one.
     *
     * @param nonBackground share of pixels that differ from the top-left pixel
     */
    public record Stats(int width, int height, int distinctColors, double nonBackground) {

        /** Fewer than 4 colours, or under 0.02 % of pixels (about 260 at 1440 x 900) differ from the background. */
        public boolean blank() {
            return distinctColors < 4 || nonBackground < 0.0002;
        }

        @Override
        public String toString() {
            return String.format("%dx%d colours=%d content=%.1f%%", width, height, distinctColors, nonBackground * 100);
        }
    }

    public static Stats stats(Image image) {
        int[] argb = pixels(image);
        Set<Integer> distinct = new HashSet<>();
        int background = argb.length == 0 ? 0 : argb[0];
        long differing = 0;
        for (int v : argb) {
            if (distinct.size() < 100_000) {
                distinct.add(v);
            }
            if (v != background) {
                differing++;
            }
        }
        return new Stats((int) image.getWidth(), (int) image.getHeight(), distinct.size(),
                argb.length == 0 ? 0 : differing / (double) argb.length);
    }

    public static int[] pixels(Image image) {
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        int[] argb = new int[w * h];
        image.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, 0, w);
        return argb;
    }

    /** Depth-first search that also descends into sub scene roots. */
    public static <T> List<T> find(Node node, Class<T> type) {
        List<T> out = new ArrayList<>();
        collect(node, type, out);
        return out;
    }

    private static <T> void collect(Node node, Class<T> type, List<T> out) {
        if (type.isInstance(node)) {
            out.add(type.cast(node));
        }
        if (node instanceof SubScene sub && sub.getRoot() != null) {
            collect(sub.getRoot(), type, out);
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                collect(child, type, out);
            }
        }
    }
}
