package com.terrascope.ui.capture;

import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.service.PacketStore;
import com.terrascope.service.PacketView;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.Tips;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The packet list of DESIGN §E/§F4: a {@link Tables#packet} table over a {@link PacketView}. Its
 * items are a {@link RowList} (a count), every cell reads its packet from a small
 * {@link SummaryCache}, rows carry {@code :proto-<family>} and {@code :problem}. "Follow latest"
 * keeps the newest row in sight and switches itself off when the user scrolls or selects.
 * Use on the JavaFX thread.
 */
final class PacketTable {

    static final int ADDRESS_CHARS = 15;
    static final int IPV6_ADDRESS_CHARS = 39;
    private static final PseudoClass PROBLEM = PseudoClass.getPseudoClass("problem");
    private static final Map<ProtocolFamily, PseudoClass> FAMILIES = new EnumMap<>(ProtocolFamily.class);

    static {
        for (ProtocolFamily family : ProtocolFamily.values()) {
            FAMILIES.put(family, PseudoClass.getPseudoClass(Glyph.rowPseudoClass(family)));
        }
    }

    private final TableView<Integer> table = Tables.packet(new TableView<>());
    private final BooleanProperty follow = new SimpleBooleanProperty(this, "follow", true);
    private final TableColumn<Integer, String> source;
    private final TableColumn<Integer, String> destination;
    private RowList rows = new RowList();
    private PacketStore store;
    private PacketView view;
    private SummaryCache cache;
    private long firstNanos = Long.MIN_VALUE;
    private boolean programmatic;
    private int addressChars = ADDRESS_CHARS;
    private IntConsumer onSelected = index -> { };
    private Consumer<PacketSummary> onFollowStream = s -> { };
    private Consumer<String> onFilterHost = address -> { };

    PacketTable() {
        table.setAccessibleText("Packet list");
        table.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
        table.setItems(rows);
        table.setRowFactory(t -> new PacketRow());

        TableColumn<Integer, Integer> glyph = new TableColumn<>("");
        glyph.setCellValueFactory(f -> new ReadOnlyObjectWrapper<>(f.getValue()));
        glyph.setCellFactory(c -> new GlyphCell());
        glyph.getStyleClass().add("ts-glyph-cell");
        glyph.setMinWidth(20);
        glyph.setPrefWidth(20);
        glyph.setMaxWidth(20);
        glyph.setResizable(false);

        TableColumn<Integer, Integer> number = Tables.numeric("No.", row -> summary(row).number(),
                n -> Integer.toString(n), 7);
        TableColumn<Integer, String> time = Tables.numeric("Time",
                row -> CaptureText.relativeTime(summary(row).timestampNanos(), firstNanos()), s -> s, 12);
        source = Tables.mono("Source", row -> address(summary(row).source()), ADDRESS_CHARS);
        destination = Tables.mono("Destination", row -> address(summary(row).destination()), ADDRESS_CHARS);
        TableColumn<Integer, String> protocol = Tables.mono("Protocol", row -> summary(row).protocol().label(), 8);
        TableColumn<Integer, Integer> length = Tables.numeric("Length", row -> summary(row).originalLength(),
                n -> Integer.toString(n), 6);
        TableColumn<Integer, Integer> info = new TableColumn<>("INFO");
        info.setCellValueFactory(f -> new ReadOnlyObjectWrapper<>(f.getValue()));
        info.setCellFactory(c -> new InfoCell());
        info.setPrefWidth(420);
        info.setMinWidth(160);

        List<TableColumn<Integer, ?>> columns = List.of(glyph, number, time, source, destination, protocol, length, info);
        for (TableColumn<Integer, ?> column : columns) {
            column.setSortable(false);
            column.setReorderable(false);
        }
        table.getColumns().setAll(columns);

        table.getSelectionModel().selectedIndexProperty().addListener((obs, was, now) -> {
            if (!programmatic) {
                follow.set(false);
            }
            int row = now.intValue();
            onSelected.accept(row >= 0 && view != null && row < rows.size() ? view.packetIndex(row) : -1);
        });
        table.addEventFilter(ScrollEvent.SCROLL, e -> follow.set(false));
        table.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (e.getTarget() instanceof Node target && inScrollBar(target)) {
                follow.set(false);
            }
        });
        follow.addListener((obs, was, now) -> {
            if (now) {
                scrollToEnd();
            }
        });
        table.setContextMenu(contextMenu());
    }

    Node node() {
        return table;
    }

    TableView<Integer> table() {
        return table;
    }

    BooleanProperty followProperty() {
        return follow;
    }

    void setOnSelected(IntConsumer handler) {
        onSelected = handler;
    }

    void setOnFollowStream(Consumer<PacketSummary> handler) {
        onFollowStream = handler;
    }

    void setOnFilterHost(Consumer<String> handler) {
        onFilterHost = handler;
    }

    void setPlaceholder(Node placeholder) {
        table.setPlaceholder(placeholder);
    }

    /** Shows {@code view} (empty until {@link #grow} is called). The old view must be closed by the caller after this. */
    void attach(PacketStore store, PacketView view) {
        if (this.store != store) {
            firstNanos = Long.MIN_VALUE;
        }
        this.store = store;
        this.view = view;
        this.cache = new SummaryCache(view::summary, 512);
        replaceRows();
    }

    /** Forgets the store and the view: the table shows nothing and reads nothing. */
    void detach() {
        store = null;
        view = null;
        cache = null;
        firstNanos = Long.MIN_VALUE;
        replaceRows();
    }

    /** A new session: the relative times start again. */
    void resetTimeBase() {
        firstNanos = Long.MIN_VALUE;
    }

    /** The view has {@code count} rows now. */
    void grow(int count) {
        if (view == null || count <= rows.size()) {
            return;
        }
        rows.grow(count);
        if (follow.get()) {
            scrollToEnd();
        }
    }

    int rowCount() {
        return rows.size();
    }

    PacketView view() {
        return view;
    }

    /** Store index of the selected packet, or -1. */
    int selectedPacket() {
        int row = table.getSelectionModel().getSelectedIndex();
        return row >= 0 && view != null && row < rows.size() ? view.packetIndex(row) : -1;
    }

    PacketSummary selectedSummary() {
        int row = table.getSelectionModel().getSelectedIndex();
        return row >= 0 && cache != null && row < rows.size() ? summary(row) : null;
    }

    /** Selects the row showing this packet; false when it is not (yet) in the view. Follow latest stays as it is. */
    boolean selectPacket(int packetIndex) {
        if (view == null || packetIndex < 0) {
            return false;
        }
        int row = view.rowOf(packetIndex);
        if (row < 0 || row >= rows.size()) {
            return false;
        }
        programmatic = true;
        try {
            table.getSelectionModel().clearAndSelect(row);
        } finally {
            programmatic = false;
        }
        table.scrollTo(Math.max(0, row - 3));
        return true;
    }

    /** Selects a row as the user would: Follow latest switches off. */
    void selectRow(int row) {
        if (row >= 0 && row < rows.size()) {
            table.getSelectionModel().clearAndSelect(row);
            table.scrollTo(Math.max(0, row - 3));
        }
    }

    void clearSelection() {
        programmatic = true;
        try {
            table.getSelectionModel().clearSelection();
        } finally {
            programmatic = false;
        }
    }

    PacketSummary summary(int row) {
        return cache.get(row);
    }

    long firstNanos() {
        if (firstNanos == Long.MIN_VALUE && store != null && store.size() > 0) {
            firstNanos = store.summary(0).timestampNanos();
        }
        return firstNanos == Long.MIN_VALUE ? 0 : firstNanos;
    }

    private void replaceRows() {
        programmatic = true;
        try {
            table.getSelectionModel().clearSelection();
            rows = new RowList();
            table.setItems(rows);
        } finally {
            programmatic = false;
        }
    }

    private void scrollToEnd() {
        if (!rows.isEmpty()) {
            table.scrollTo(rows.size() - 1);
        }
    }

    private String address(String address) {
        if (address.length() > addressChars && addressChars < IPV6_ADDRESS_CHARS) {
            addressChars = Math.min(IPV6_ADDRESS_CHARS, address.length());
            int chars = addressChars;
            Platform.runLater(() -> {
                for (TableColumn<Integer, String> column : List.of(source, destination)) {
                    double width = Tables.columnWidth(column.getText(), chars);
                    column.setMinWidth(width);
                    column.setPrefWidth(width);
                }
            });
        }
        return address;
    }

    private static boolean inScrollBar(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n instanceof ScrollBar) {
                return true;
            }
            if (n instanceof TableView<?>) {
                return false;
            }
        }
        return false;
    }

    private ContextMenu contextMenu() {
        MenuItem followStream = new MenuItem("Follow stream");
        MenuItem filterSource = new MenuItem();
        MenuItem filterDestination = new MenuItem();
        MenuItem copy = new MenuItem("Copy row");
        ContextMenu menu = new ContextMenu(followStream, new SeparatorMenuItem(), filterSource, filterDestination,
                new SeparatorMenuItem(), copy);
        menu.setOnShowing(e -> {
            PacketSummary s = selectedSummary();
            boolean none = s == null;
            followStream.setDisable(none || !CaptureText.followable(s));
            filterSource.setText(none ? "Filter capture on the source" : "Filter capture on " + s.source());
            filterDestination.setText(none ? "Filter capture on the destination" : "Filter capture on " + s.destination());
            filterSource.setDisable(none);
            filterDestination.setDisable(none);
            copy.setDisable(none);
        });
        followStream.setOnAction(e -> {
            PacketSummary s = selectedSummary();
            if (s != null) {
                onFollowStream.accept(s);
            }
        });
        filterSource.setOnAction(e -> {
            PacketSummary s = selectedSummary();
            if (s != null) {
                onFilterHost.accept(s.source());
            }
        });
        filterDestination.setOnAction(e -> {
            PacketSummary s = selectedSummary();
            if (s != null) {
                onFilterHost.accept(s.destination());
            }
        });
        copy.setOnAction(e -> {
            PacketSummary s = selectedSummary();
            if (s != null) {
                ClipboardContent content = new ClipboardContent();
                content.putString(CaptureText.rowText(s, firstNanos()));
                Clipboard.getSystemClipboard().setContent(content);
            }
        });
        return menu;
    }

    // Rows and cells ------------------------------------------------------------------------------

    private final class PacketRow extends TableRow<Integer> {
        @Override
        protected void updateItem(Integer row, boolean empty) {
            super.updateItem(row, empty);
            PacketSummary s = empty || row == null || cache == null || row >= rows.size() ? null : summary(row);
            ProtocolFamily family = s == null ? null : s.protocol().family();
            for (Map.Entry<ProtocolFamily, PseudoClass> entry : FAMILIES.entrySet()) {
                pseudoClassStateChanged(entry.getValue(), entry.getKey() == family);
            }
            pseudoClassStateChanged(PROBLEM, s != null && s.problem());
            setAccessibleText(s == null ? null : CaptureText.rowText(s, firstNanos()));
        }
    }

    private final class GlyphCell extends TableCell<Integer, Integer> {
        private final Region glyph = Glyph.SQUARE.node();
        private ProtocolFamily shown;

        GlyphCell() {
            setAlignment(Pos.CENTER);
            getStyleClass().add("ts-glyph-cell");
        }

        @Override
        protected void updateItem(Integer row, boolean empty) {
            super.updateItem(row, empty);
            setText(null);
            if (empty || row == null || cache == null || row >= rows.size()) {
                setGraphic(null);
                return;
            }
            ProtocolFamily family = summary(row).protocol().family();
            if (family != shown) {
                shown = family;
                glyph.setStyle("-fx-shape: \"" + Glyph.of(family).path() + "\";");
                glyph.setAccessibleText(family.label());
            }
            setGraphic(glyph);
        }
    }

    private final class InfoCell extends TableCell<Integer, Integer> {
        private final Region mark = Glyph.TRIANGLE.mark();
        private final Label reasons = new Label();
        private final Label info = new Label();
        private final HBox box = new HBox(6, mark, reasons, info);

        InfoCell() {
            mark.getStyleClass().add("ts-problem-mark");
            reasons.getStyleClass().add("ts-problem-reason");
            reasons.setMinWidth(Region.USE_PREF_SIZE);
            info.getStyleClass().add("ts-packet-info");
            info.setMinWidth(0);
            info.setTextOverrun(OverrunStyle.ELLIPSIS);
            HBox.setHgrow(info, Priority.ALWAYS);
            box.setAlignment(Pos.CENTER_LEFT);
            box.setMinWidth(0);
        }

        @Override
        protected void updateItem(Integer row, boolean empty) {
            super.updateItem(row, empty);
            setText(null);
            if (empty || row == null || cache == null || row >= rows.size()) {
                setGraphic(null);
                setTooltip(null);
                return;
            }
            PacketSummary s = summary(row);
            String problems = CaptureText.problemLabels(s.notes());
            boolean problem = !problems.isEmpty();
            mark.setVisible(problem);
            mark.setManaged(problem);
            reasons.setVisible(problem);
            reasons.setManaged(problem);
            reasons.setText(problems);
            String text = CaptureText.infoWithPlainNotes(s);
            info.setText(text);
            setGraphic(box);
        }

        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            String text = info.getText();
            boolean cut = getGraphic() != null && text != null && info.prefWidth(-1) > info.getWidth() + 0.5;
            if (cut && (getTooltip() == null || !text.equals(getTooltip().getText()))) {
                setTooltip(Tips.create(text));
            } else if (!cut && getTooltip() != null) {
                setTooltip(null);
            }
        }
    }
}
