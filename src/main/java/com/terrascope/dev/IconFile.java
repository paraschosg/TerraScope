package com.terrascope.dev;

import com.terrascope.ui.kit.BrandMark;
import com.terrascope.ui.kit.Palette;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;

import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes the Windows icon of the portable build ({@code tools/portable.ps1}): the brand mark on a
 * light rounded tile, so it reads on light and dark taskbars, at 16 to 256 px in one {@code .ico}
 * (PNG entries, Windows Vista and later). Drawn from {@link BrandMark}, so it always matches the logo.
 *
 * <pre>java -cp terrascope-0.1.0-all.jar com.terrascope.dev.IconFile target\portable\terrascope.ico</pre>
 */
public final class IconFile {

    static final int[] SIZES = {16, 20, 24, 32, 40, 48, 64, 128, 256};

    private IconFile() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: IconFile <output.ico>");
            System.exit(64);
        }
        FxToolkit.start();
        List<byte[]> pngs = new ArrayList<>();
        for (int size : SIZES) {
            pngs.add(FxToolkit.call(() -> png(size)));
        }
        Path out = Path.of(args[0]).toAbsolutePath();
        Files.createDirectories(out.getParent());
        Files.write(out, ico(SIZES, pngs));
        System.out.println("Wrote " + out + " (" + SIZES.length + " sizes)");
        System.exit(0);
    }

    /** The tile at {@code size} px as PNG bytes. JavaFX thread. */
    static byte[] png(int size) throws IOException {
        Canvas canvas = new Canvas(size, size);
        GraphicsContext g = canvas.getGraphicsContext2D();
        double inset = size <= 20 ? 0 : size * 0.04;
        double tile = size - 2 * inset;
        double radius = tile * 0.22;
        g.setFill(Palette.SURFACE);
        g.fillRoundRect(inset, inset, tile, tile, radius * 2, radius * 2);
        if (size >= 32) {
            g.setStroke(Palette.BORDER);
            g.setLineWidth(Math.max(1, size / 64.0));
            double half = g.getLineWidth() / 2;
            g.strokeRoundRect(inset + half, inset + half, tile - 2 * half, tile - 2 * half, radius * 2, radius * 2);
        }
        int mark = (int) Math.round(tile * (size <= 20 ? 1.0 : 0.86));
        g.drawImage(BrandMark.image(mark), (size - mark) / 2.0, (size - mark) / 2.0);
        SnapshotParameters parameters = new SnapshotParameters();
        parameters.setFill(Color.TRANSPARENT);
        WritableImage image = canvas.snapshot(parameters, null);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(SwingFXUtils.fromFXImage(image, null), "png", bytes);
        return bytes.toByteArray();
    }

    /** An ICO file holding the PNGs: ICONDIR, one ICONDIRENTRY per image, then the images. */
    static byte[] ico(int[] sizes, List<byte[]> pngs) {
        int count = pngs.size();
        int offset = 6 + 16 * count;
        int total = offset + pngs.stream().mapToInt(p -> p.length).sum();
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 0).putShort((short) 1).putShort((short) count);
        for (int i = 0; i < count; i++) {
            int size = sizes[i];
            out.put((byte) (size >= 256 ? 0 : size)).put((byte) (size >= 256 ? 0 : size));
            out.put((byte) 0).put((byte) 0);
            out.putShort((short) 1).putShort((short) 32);
            out.putInt(pngs.get(i).length).putInt(offset);
            offset += pngs.get(i).length;
        }
        for (byte[] png : pngs) {
            out.put(png);
        }
        return out.array();
    }
}
