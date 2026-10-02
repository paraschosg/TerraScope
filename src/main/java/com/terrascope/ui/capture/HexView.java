package com.terrascope.ui.capture;

import com.terrascope.ui.kit.Tables;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * The hex dump of DESIGN §E ({@code ts-hex}): 20 px lines of offset, hex bytes and ASCII, in a
 * virtualised list. The bytes of the selected field are filled accent-muted with an accent
 * underline; clicking a byte reports its offset. Sixteen bytes per line, eight when the pane is
 * too narrow for sixteen. Use on the JavaFX thread.
 */
final class HexView {

    private final ListView<Integer> list = new ListView<>();
    private final ObservableList<Integer> lines = FXCollections.observableArrayList();
    private byte[] bytes = new byte[0];
    private int highlightStart = -1;
    private int highlightEnd = -1;
    private int perLine = 16;
    private IntConsumer onByteClicked = offset -> { };

    HexView() {
        list.getStyleClass().add("ts-hex");
        list.setItems(lines);
        list.setFixedCellSize(20);
        list.setFocusTraversable(false);
        list.setAccessibleText("Packet bytes");
        list.setCellFactory(l -> new LineCell());
        list.widthProperty().addListener((obs, was, now) -> {
            int fits = now.doubleValue() >= neededWidth(16) ? 16 : 8;
            if (fits != perLine) {
                perLine = fits;
                rebuildLines();
            }
        });
    }

    Node node() {
        return list;
    }

    void setOnByteClicked(IntConsumer handler) {
        onByteClicked = handler;
    }

    void show(byte[] data) {
        bytes = data == null ? new byte[0] : data;
        highlightStart = -1;
        highlightEnd = -1;
        rebuildLines();
        list.scrollTo(0);
    }

    void clear() {
        show(new byte[0]);
    }

    /** Highlights {@code length} bytes from {@code offset} and scrolls them into sight; length 0 removes it. */
    void highlight(int offset, int length) {
        if (offset < 0 || length <= 0) {
            highlightStart = -1;
            highlightEnd = -1;
        } else {
            highlightStart = offset;
            highlightEnd = Math.min(bytes.length, offset + length);
            reveal();
        }
        list.refresh();
    }

    /** Scrolls the highlighted bytes into sight when they are not. */
    private void reveal() {
        if (highlightStart < 0) {
            return;
        }
        int line = highlightStart / perLine;
        int last = Math.max(line, (highlightEnd - 1) / perLine);
        if (list.lookup(".virtual-flow") instanceof VirtualFlow<?> flow && flow.getFirstVisibleCell() != null
                && flow.getLastVisibleCell() != null) {
            int first = flow.getFirstVisibleCell().getIndex();
            int end = flow.getLastVisibleCell().getIndex();
            if (line >= first && last < end) {
                return;
            }
        }
        list.scrollTo(Math.max(0, line - 1));
    }

    int highlightStart() {
        return highlightStart;
    }

    int highlightLength() {
        return highlightStart < 0 ? 0 : highlightEnd - highlightStart;
    }

    private void rebuildLines() {
        int count = CaptureText.hexLines(bytes.length, perLine);
        List<Integer> indexes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            indexes.add(i);
        }
        lines.setAll(indexes);
        list.refresh();
        reveal();
    }

    private static double neededWidth(int bytesPerLine) {
        double glyph = Tables.glyphWidth(com.terrascope.ui.kit.Theme.mono(12));
        // offset 4 + gap 2, bytes 3 each + middle gap 1, gap 2, ascii 1 each, cell padding 16 and scroll bar 12
        return glyph * (6 + bytesPerLine * 3 + 1 + 2 + bytesPerLine) + 16 + 12 + 8;
    }

    private final class LineCell extends ListCell<Integer> {
        private final Label offset = new Label();
        private final Label[] hex = new Label[16];
        private final Label[] ascii = new Label[16];
        private final HBox box = new HBox();

        LineCell() {
            offset.getStyleClass().add("ts-hex-offset");
            offset.setMinWidth(Region.USE_PREF_SIZE);
            Region gapOffset = gap("ts-hex-gap");
            Region gapMiddle = gap("ts-hex-gap-small");
            Region gapAscii = gap("ts-hex-gap");
            List<Node> children = new ArrayList<>();
            children.add(offset);
            children.add(gapOffset);
            for (int i = 0; i < 16; i++) {
                hex[i] = byteLabel(i, "ts-hex-byte");
                children.add(hex[i]);
                if (i == 7) {
                    children.add(gapMiddle);
                }
            }
            children.add(gapAscii);
            for (int i = 0; i < 16; i++) {
                ascii[i] = byteLabel(i, "ts-hex-char");
                children.add(ascii[i]);
            }
            box.getChildren().setAll(children);
            box.setAlignment(Pos.CENTER_LEFT);
            box.getStyleClass().add("ts-hex-row");
            setText(null);
        }

        private Region gap(String styleClass) {
            Region gap = new Region();
            gap.getStyleClass().add(styleClass);
            return gap;
        }

        private Label byteLabel(int column, String styleClass) {
            Label label = new Label();
            label.getStyleClass().add(styleClass);
            label.setMinWidth(Region.USE_PREF_SIZE);
            label.setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && getItem() != null) {
                    int at = getItem() * perLine + column;
                    if (at < bytes.length) {
                        onByteClicked.accept(at);
                    }
                }
            });
            return label;
        }

        @Override
        protected void updateItem(Integer line, boolean empty) {
            super.updateItem(line, empty);
            setText(null);
            if (empty || line == null) {
                setGraphic(null);
                return;
            }
            int start = line * perLine;
            offset.setText(CaptureText.hexOffset(start));
            for (int i = 0; i < 16; i++) {
                boolean used = i < perLine;
                hex[i].setManaged(used);
                hex[i].setVisible(used);
                ascii[i].setManaged(used);
                ascii[i].setVisible(used);
                int at = start + i;
                boolean present = used && at < bytes.length;
                hex[i].setText(present ? CaptureText.hexByte(bytes[at]) : "  ");
                char c = present ? CaptureText.printable(bytes[at]) : ' ';
                ascii[i].setText(String.valueOf(c));
                boolean dot = present && c == '.' && (bytes[at] & 0xff) != '.';
                mark(ascii[i], "ts-hex-dot", dot);
                boolean selected = present && at >= highlightStart && at < highlightEnd;
                mark(hex[i], "ts-hex-selected", selected);
                mark(ascii[i], "ts-hex-selected", selected);
            }
            box.getChildren().get(10).setManaged(perLine > 8);
            setGraphic(box);
        }

        private void mark(Label label, String styleClass, boolean on) {
            boolean has = label.getStyleClass().contains(styleClass);
            if (on && !has) {
                label.getStyleClass().add(styleClass);
            } else if (!on && has) {
                label.getStyleClass().remove(styleClass);
            }
        }
    }
}
