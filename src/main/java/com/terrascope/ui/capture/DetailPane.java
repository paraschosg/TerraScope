package com.terrascope.ui.capture;

import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.Icon;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The lower half of the capture screen: the detail tree ({@code ts-detail-tree}: layers with their
 * family glyph and a malformed flag, fields as name and mono value) beside the hex dump. Selecting
 * a field highlights its bytes; clicking a byte selects the narrowest field around it. Fields
 * offer "Apply as filter", "Prepare as filter" and "Copy value". Use on the JavaFX thread.
 */
final class DetailPane {

    static final String NOTHING_SELECTED = "Select a packet to see its layers and bytes.";
    private static final PseudoClass LAYER = PseudoClass.getPseudoClass("layer");

    /** The first row of the tree: the frame itself. */
    record Frame(PacketSummary summary, int length) {
    }

    private final TreeView<Object> tree = new TreeView<>();
    private final HexView hex = new HexView();
    private final StackPane treeHolder = new StackPane();
    private final StackPane hexHolder = new StackPane();
    private final SplitPane split = new SplitPane();
    private final EmptyState nothing = new EmptyState(Icon.PACKAGE, NOTHING_SELECTED, null);
    private final Map<String, Boolean> expanded = new HashMap<>();
    private final ZoneId zone;
    private PacketDetail detail;
    private Consumer<String> onApplyFilter = f -> { };
    private Consumer<String> onPrepareFilter = f -> { };
    private boolean populating;

    DetailPane(ZoneId zone) {
        this.zone = zone;
        tree.getStyleClass().add("ts-detail-tree");
        tree.setShowRoot(false);
        tree.setFixedCellSize(-1);
        tree.setAccessibleText("Packet layers and fields");
        tree.setCellFactory(t -> new DetailCell());
        tree.getSelectionModel().selectedItemProperty().addListener((obs, was, now) -> highlight(now));
        tree.setContextMenu(contextMenu());
        hex.setOnByteClicked(this::byteClicked);
        nothing.getStyleClass().add("ts-capture-nothing");
        treeHolder.getChildren().setAll(nothing);
        hexHolder.getChildren().setAll(hex.node());
        treeHolder.setMinWidth(0);
        hexHolder.setMinWidth(0);
        split.getItems().setAll(treeHolder, hexHolder);
        split.setDividerPositions(0.55);
        SplitPane.setResizableWithParent(hexHolder, true);
    }

    Node node() {
        return split;
    }

    TreeView<Object> tree() {
        return tree;
    }

    HexView hex() {
        return hex;
    }

    void setOnApplyFilter(Consumer<String> handler) {
        onApplyFilter = handler;
    }

    void setOnPrepareFilter(Consumer<String> handler) {
        onPrepareFilter = handler;
    }

    PacketDetail detail() {
        return detail;
    }

    /** Shows a decoded packet; layers keep the open or closed state the user gave them. */
    void show(PacketDetail detail, byte[] bytes, long firstNanos) {
        populating = true;
        try {
            this.detail = detail;
            TreeItem<Object> root = new TreeItem<>("root");
            PacketSummary s = detail.summary();
            TreeItem<Object> frame = new TreeItem<>(new Frame(s, bytes.length));
            frame.getChildren().addAll(List.of(
                    leaf(PacketField.of("Arrival time", Formats.timeSeconds(s.timestamp(), zone) + "."
                            + String.format("%06d", s.timestamp().getNano() / 1000), -1, 0)),
                    leaf(PacketField.of("Since first packet", CaptureText.relativeTime(s.timestampNanos(), firstNanos) + " s", -1, 0)),
                    leaf(PacketField.of("Length on wire", Formats.plural(s.originalLength(), "byte", "bytes"), -1, 0)),
                    leaf(PacketField.of("Captured length", Formats.plural(s.capturedLength(), "byte", "bytes"), -1, 0))));
            remember(frame, "Frame", false);
            root.getChildren().add(frame);
            List<PacketLayer> layers = detail.layers();
            for (int i = 0; i < layers.size(); i++) {
                PacketLayer layer = layers.get(i);
                TreeItem<Object> item = new TreeItem<>(layer);
                for (PacketField field : layer.fields()) {
                    item.getChildren().add(fieldItem(field));
                }
                remember(item, layer.name(), i == layers.size() - 1);
                root.getChildren().add(item);
            }
            tree.setRoot(root);
            treeHolder.getChildren().setAll(tree);
            hex.show(bytes);
        } finally {
            populating = false;
        }
    }

    /** Back to "Select a packet…". */
    void clear() {
        detail = null;
        tree.setRoot(null);
        treeHolder.getChildren().setAll(nothing);
        hex.clear();
    }

    /** Selects the first field matching {@code test}, expanding its layer; false when none does. */
    boolean selectField(java.util.function.Predicate<PacketField> test) {
        TreeItem<Object> found = find(tree.getRoot(), test);
        if (found == null) {
            return false;
        }
        select(found);
        return true;
    }

    private TreeItem<Object> find(TreeItem<Object> item, java.util.function.Predicate<PacketField> test) {
        if (item == null) {
            return null;
        }
        if (item.getValue() instanceof PacketField field && test.test(field)) {
            return item;
        }
        for (TreeItem<Object> child : item.getChildren()) {
            TreeItem<Object> found = find(child, test);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private void select(TreeItem<Object> item) {
        for (TreeItem<Object> parent = item.getParent(); parent != null; parent = parent.getParent()) {
            parent.setExpanded(true);
        }
        tree.getSelectionModel().select(item);
        int row = tree.getRow(item);
        if (row >= 0) {
            tree.scrollTo(Math.max(0, row - 2));
        }
    }

    private void remember(TreeItem<Object> item, String key, boolean openByDefault) {
        item.setExpanded(expanded.getOrDefault(key, openByDefault));
        item.expandedProperty().addListener((obs, was, now) -> {
            if (!populating) {
                expanded.put(key, now);
            }
        });
    }

    private static TreeItem<Object> leaf(PacketField field) {
        return new TreeItem<>(field);
    }

    private static TreeItem<Object> fieldItem(PacketField field) {
        TreeItem<Object> item = new TreeItem<>(field);
        for (PacketField child : field.children()) {
            item.getChildren().add(fieldItem(child));
        }
        return item;
    }

    private void highlight(TreeItem<Object> item) {
        if (item == null) {
            hex.highlight(-1, 0);
            return;
        }
        switch (item.getValue()) {
            case PacketField field -> hex.highlight(field.offset(), field.length());
            case PacketLayer layer -> hex.highlight(layer.offset(), layer.length());
            default -> hex.highlight(-1, 0);
        }
    }

    private void byteClicked(int offset) {
        if (detail == null) {
            return;
        }
        Object target = CaptureText.narrowestAt(detail, offset);
        if (target == null) {
            return;
        }
        TreeItem<Object> item = findValue(tree.getRoot(), target);
        if (item != null) {
            select(item);
            tree.requestFocus();
        }
    }

    private TreeItem<Object> findValue(TreeItem<Object> item, Object value) {
        if (item == null) {
            return null;
        }
        if (item.getValue() == value) {
            return item;
        }
        for (TreeItem<Object> child : item.getChildren()) {
            TreeItem<Object> found = findValue(child, value);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private ContextMenu contextMenu() {
        MenuItem apply = new MenuItem("Apply as filter");
        MenuItem prepare = new MenuItem("Prepare as filter");
        MenuItem copy = new MenuItem("Copy value");
        ContextMenu menu = new ContextMenu(apply, prepare, new SeparatorMenuItem(), copy);
        menu.setOnShowing(e -> {
            String expression = selectedExpression();
            apply.setDisable(expression == null);
            prepare.setDisable(expression == null);
            copy.setDisable(tree.getSelectionModel().getSelectedItem() == null);
        });
        apply.setOnAction(e -> {
            String expression = selectedExpression();
            if (expression != null) {
                onApplyFilter.accept(expression);
            }
        });
        prepare.setOnAction(e -> {
            String expression = selectedExpression();
            if (expression != null) {
                onPrepareFilter.accept(expression);
            }
        });
        copy.setOnAction(e -> {
            TreeItem<Object> item = tree.getSelectionModel().getSelectedItem();
            if (item != null) {
                ClipboardContent content = new ClipboardContent();
                content.putString(copyText(item.getValue()));
                Clipboard.getSystemClipboard().setContent(content);
            }
        });
        return menu;
    }

    private String selectedExpression() {
        TreeItem<Object> item = tree.getSelectionModel().getSelectedItem();
        return item != null && item.getValue() instanceof PacketField field ? field.filterExpression() : null;
    }

    private static String copyText(Object value) {
        return switch (value) {
            case PacketField field -> field.value();
            case PacketLayer layer -> CaptureText.layerTitle(layer);
            case Frame frame -> CaptureText.frameTitle(frame.summary());
            default -> String.valueOf(value);
        };
    }

    private static final class DetailCell extends TreeCell<Object> {
        private final Region glyph = Glyph.SQUARE.node();
        private final Label title = new Label();
        private final Chip malformed = Chip.table(Chip.Variant.DANGER, "Malformed");
        private final HBox layerBox = new HBox(8, glyph, title, malformed);
        private final Label name = new Label();
        private final Label value = new Label();
        private final HBox fieldBox = new HBox(0, name, value);

        DetailCell() {
            title.setMinWidth(0);
            title.setTextOverrun(OverrunStyle.ELLIPSIS);
            title.getStyleClass().add("ts-layer-title");
            layerBox.setAlignment(Pos.CENTER_LEFT);
            layerBox.setMinWidth(0);
            name.getStyleClass().add("ts-field-name");
            name.setMinWidth(Region.USE_PREF_SIZE);
            value.getStyleClass().add("ts-field-value");
            value.setMinWidth(0);
            value.setTextOverrun(OverrunStyle.ELLIPSIS);
            fieldBox.setAlignment(Pos.CENTER_LEFT);
            fieldBox.setMinWidth(0);
        }

        @Override
        protected void updateItem(Object item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            pseudoClassStateChanged(LAYER, !empty && (item instanceof PacketLayer || item instanceof Frame));
            if (empty || item == null) {
                setGraphic(null);
                setAccessibleText(null);
                return;
            }
            switch (item) {
                case PacketLayer layer -> {
                    glyph.setStyle("-fx-shape: \"" + Glyph.of(layer.family()).path() + "\";");
                    glyph.getStyleClass().removeIf(c -> c.startsWith("ts-family-"));
                    glyph.getStyleClass().add(Glyph.familyStyleClass(layer.family()));
                    glyph.setVisible(true);
                    title.setText(CaptureText.layerTitle(layer));
                    malformed.setVisible(layer.malformed());
                    malformed.setManaged(layer.malformed());
                    setGraphic(layerBox);
                    setAccessibleText(title.getText() + (layer.malformed() ? ", malformed" : ""));
                }
                case Frame frame -> {
                    glyph.getStyleClass().removeIf(c -> c.startsWith("ts-family-"));
                    glyph.getStyleClass().add(Glyph.familyStyleClass(frame.summary().protocol().family()));
                    glyph.setStyle("-fx-shape: \"" + Glyph.of(frame.summary().protocol().family()).path() + "\";");
                    title.setText(CaptureText.frameTitle(frame.summary()));
                    malformed.setVisible(false);
                    malformed.setManaged(false);
                    setGraphic(layerBox);
                    setAccessibleText(title.getText());
                }
                case PacketField field -> {
                    boolean hasValue = field.value() != null && !field.value().isEmpty();
                    name.setText(hasValue ? field.name() + ": " : field.name());
                    value.setText(hasValue ? field.value() : "");
                    setGraphic(fieldBox);
                    setAccessibleText(CaptureText.fieldText(field));
                }
                default -> {
                    setGraphic(null);
                    setText(String.valueOf(item));
                }
            }
        }
    }
}
