package com.terrascope.dev;

import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.kit.Palette;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Renders registered {@link Shots} to PNG without ever showing a window, then exits. The team's
 * eyes: run it, open the pictures, compare with docs/DESIGN.md.
 *
 * <pre>
 *   tools/snap.sh &lt;shot | group | all | list&gt; [scale]      e.g.  tools/snap.sh kit 2
 *   java ... com.terrascope.dev.SnapshotHarness &lt;shot | group | all | list&gt; [scale] [--out dir] [--timeout s]
 *        [--crop x,y,w,h[,zoom]]     also write a magnified crop (logical pixels) as &lt;file&gt;-crop.png
 * </pre>
 *
 * Writes {@code .snapshots/<shot>@<scale>x.png}. Exit code 0 when every shot was written and
 * none is blank; 2 when a shot threw or came out blank; 64 for bad arguments; 3 when the
 * watchdog had to stop a hanging run. Animations are switched off so that pictures do not
 * depend on timing. Shots never show a {@code Stage}: a decorated stage steals the foreground
 * even off-screen.
 */
public final class SnapshotHarness {

    /** The outcome of one shot. */
    public record Result(String name, Path file, Snapshots.Stats stats, long millis, Throwable failure) {

        public boolean ok() {
            return failure == null && stats != null && !stats.blank();
        }

        public String line() {
            if (failure != null) {
                return String.format("FAIL  %-28s %s", name, failure);
            }
            return String.format("%s %-28s %5d ms  %s", stats.blank() ? "BLANK" : "ok   ", name, millis, stats);
        }
    }

    private SnapshotHarness() {
    }

    /** Renders one shot. Call off the JavaFX thread; starts the toolkit when needed. Never throws. */
    public static Result shoot(Shots.Entry entry, double scale, Path outDir) {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
        long start = System.nanoTime();
        Path file = outDir.resolve(fileName(entry.name(), scale));
        try (ShotContext context = new ShotContext(scale)) {
            Parent root = FxToolkit.call(() -> {
                Node node = entry.shot().build(context);
                if (node == null) {
                    throw new IllegalStateException("build() returned null");
                }
                Parent parent = node instanceof Parent p && node.getParent() == null && node.getScene() == null
                        ? p : new StackPane(node);
                Snapshots.prepare(parent, entry.width(), entry.height(), Palette.BG);
                return parent;
            });
            entry.shot().prepare(context);
            context.settle();
            WritableImage image = FxToolkit.call(() ->
                    Snapshots.render(root, entry.width(), entry.height(), scale, Palette.BG));
            Snapshots.writePng(image, file);
            Snapshots.Stats stats = Snapshots.stats(image);
            return new Result(entry.name(), file, stats, (System.nanoTime() - start) / 1_000_000, null);
        } catch (Throwable failure) {
            return new Result(entry.name(), file, null, (System.nanoTime() - start) / 1_000_000, failure);
        }
    }

    /** {@code kit-buttons@2x.png}. */
    public static String fileName(String shot, double scale) {
        String s = scale == Math.rint(scale) ? Long.toString((long) scale) : Double.toString(scale);
        return shot + "@" + s + "x.png";
    }

    public static void main(String[] args) {
        String pattern = null;
        double scale = 1;
        Path out = Path.of(".snapshots");
        int timeout = 600;
        int[] crop = null;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--out" -> out = Path.of(args[++i]);
                    case "--timeout" -> timeout = Integer.parseInt(args[++i]);
                    case "--crop" -> {
                        String[] parts = args[++i].split(",");
                        crop = new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]),
                                Integer.parseInt(parts[3]), parts.length > 4 ? Integer.parseInt(parts[4]) : 1};
                    }
                    default -> {
                        if (pattern == null) {
                            pattern = args[i];
                        } else {
                            scale = Double.parseDouble(args[i]);
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            pattern = null;
        }
        if (pattern == null || !(scale >= 0.5 && scale <= 4)) {
            System.err.println("usage: snap <shot | group | all | list> [scale 0.5..4] [--out dir] [--timeout s]");
            System.exit(64);
            return;
        }
        FxToolkit.watchdog(timeout);
        if (pattern.equals("list")) {
            for (Shots.Entry entry : Shots.all()) {
                System.out.printf(Locale.ROOT, "%-28s %4d x %-4d %s%n", entry.name(), entry.width(), entry.height(), entry.origin());
            }
            Shots.problems().forEach(p -> System.out.println("PROBLEM " + p));
            System.exit(Shots.problems().isEmpty() ? 0 : 2);
            return;
        }
        List<Shots.Entry> selected = Shots.select(pattern);
        if (selected.isEmpty()) {
            System.err.println("No shot or group named '" + pattern + "'. Try: snap list");
            System.exit(64);
            return;
        }
        FxToolkit.start();
        System.out.println("pipeline 3D=" + Platform.isSupported(ConditionalFeature.SCENE3D) + ", scale " + scale
                + ", writing to " + out.toAbsolutePath());
        List<Result> results = new ArrayList<>();
        for (Shots.Entry entry : selected) {
            Result result = shoot(entry, scale, out);
            results.add(result);
            System.out.println(result.line());
            if (result.failure() != null) {
                result.failure().printStackTrace(System.out);
            } else if (crop != null) {
                try {
                    System.out.println("      crop " + Snapshots.crop(result.file(), scale, crop[0], crop[1], crop[2], crop[3], crop[4]));
                } catch (java.io.IOException | RuntimeException e) {
                    System.out.println("      crop failed: " + e);
                }
            }
        }
        Shots.problems().forEach(p -> System.out.println("PROBLEM " + p));
        long failed = results.stream().filter(r -> !r.ok()).count() + Shots.problems().size();
        System.out.println(results.size() + " shots, " + failed + " failed");
        FxToolkit.exit(failed == 0 ? 0 : 2);
    }
}
