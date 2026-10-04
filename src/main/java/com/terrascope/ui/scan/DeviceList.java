package com.terrascope.ui.scan;

import com.terrascope.model.scan.Host;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.StateMark;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.OverrunStyle;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * The device list of the scanner: two-line rows (44 px, navigation selection), address and open
 * ports on the first line, name and vendor on the second, a NEW chip for devices this account had
 * not seen, and while comparing a {@code +}, {@code -} or {@code ~} mark with its word. Rows are
 * replaced by address, never animated. Use on the JavaFX thread.
 */
final class DeviceList {

    /** One row. {@code fresh} null = not known yet. */
    record Row(String address, Host host, boolean fresh, ScanSession.Mark mark, int changes) {
    }

    private final ObservableList<Row> rows = FXCollections.observableArrayList();
    private final ListView<Row> list = new ListView<>(rows);
    private Consumer<String> onSelected = address -> { };
    private boolean adjusting;

    DeviceList() {
        list.getStyleClass().add("ts-two-line");
        list.setFixedCellSize(44);
        list.setAccessibleText("Devices found");
        list.setCellFactory(view -> new RowCell());
        list.setMinHeight(0);
        list.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (!adjusting) {
                onSelected.accept(now == null ? null : now.address());
            }
        });
    }

    ListView<Row> node() {
        return list;
    }

    void setOnSelected(Consumer<String> handler) {
        onSelected = handler == null ? address -> { } : handler;
    }

    void setPlaceholder(String text) {
        Label label = new Label(text);
        label.getStyleClass().addAll("ts-caption", "ts-list-placeholder");
        label.setWrapText(true);
        label.setMaxWidth(260);
        list.setPlaceholder(label);
    }

    /** Replaces the rows, keeping the selected address when it is still there. Never fires selection. */
    void setRows(List<Row> next) {
        String selected = selected();
        adjusting = true;
        try {
            if (!sameAddresses(next)) {
                rows.setAll(next);
            } else {
                for (int i = 0; i < next.size(); i++) {
                    if (!Objects.equals(rows.get(i), next.get(i))) {
                        rows.set(i, next.get(i));
                    }
                }
            }
            reselect(selected);
        } finally {
            adjusting = false;
        }
    }

    /** Replaces or inserts one row in address order. Never fires selection. */
    void upsert(Row row) {
        String selected = selected();
        adjusting = true;
        try {
            int index = indexOf(row.address());
            if (index >= 0) {
                if (!rows.get(index).equals(row)) {
                    rows.set(index, row);
                }
            } else {
                int at = 0;
                while (at < rows.size() && AddressOrder.INSTANCE.compare(rows.get(at).address(), row.address()) < 0) {
                    at++;
                }
                rows.add(at, row);
            }
            reselect(selected);
        } finally {
            adjusting = false;
        }
    }

    void clear() {
        adjusting = true;
        try {
            rows.clear();
            list.getSelectionModel().clearSelection();
        } finally {
            adjusting = false;
        }
    }

    /** Selects the address (or clears with null) and scrolls to it; fires the handler. */
    void select(String address) {
        int index = address == null ? -1 : indexOf(address);
        if (index < 0) {
            list.getSelectionModel().clearSelection();
            return;
        }
        list.getSelectionModel().clearAndSelect(index);
        list.scrollTo(Math.max(0, index - 2));
    }

    String selected() {
        Row row = list.getSelectionModel().getSelectedItem();
        return row == null ? null : row.address();
    }

    List<Row> rows() {
        return new ArrayList<>(rows);
    }

    int indexOf(String address) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).address().equals(address)) {
                return i;
            }
        }
        return -1;
    }

    private boolean sameAddresses(List<Row> next) {
        if (next.size() != rows.size()) {
            return false;
        }
        for (int i = 0; i < next.size(); i++) {
            if (!next.get(i).address().equals(rows.get(i).address())) {
                return false;
            }
        }
        return true;
    }

    private void reselect(String address) {
        if (address == null) {
            return;
        }
        int index = indexOf(address);
        if (index < 0) {
            list.getSelectionModel().clearSelection();
        } else if (list.getSelectionModel().getSelectedIndex() != index) {
            list.getSelectionModel().clearAndSelect(index);
        }
    }

    /** Words of a row for its accessible text. */
    static String describe(Row row) {
        StringBuilder out = new StringBuilder(row.address());
        Host host = row.host();
        if (host != null) {
            out.append(", ").append(ScanWords.secondLine(host));
            String open = ScanWords.openPortsShort(host);
            if (!open.isEmpty()) {
                out.append(", ").append(open);
            }
            if (host.gateway()) {
                out.append(", gateway");
            }
        }
        if (row.fresh()) {
            out.append(", new device");
        }
        switch (row.mark()) {
            case ADDED -> out.append(", added since the earlier scan");
            case REMOVED -> out.append(", gone since the earlier scan");
            case CHANGED -> out.append(", ").append(row.changes()).append(row.changes() == 1 ? " change" : " changes");
            default -> {
            }
        }
        return out.toString();
    }

    private static final class RowCell extends ListCell<Row> {
        private final StackPane markSlot = new StackPane();
        private final Label address = new Label();
        private final Chip fresh = new Chip(Chip.Variant.NEW, "NEW");
        private final Label open = new Label();
        private final Label second = new Label();
        private final Label gateway = new Label("Gateway");
        private final Label change = new Label();
        private final VBox box;

        RowCell() {
            markSlot.setMinWidth(10);
            markSlot.setPrefWidth(10);
            markSlot.setAlignment(Pos.CENTER);
            address.getStyleClass().add("ts-mono");
            address.setMinWidth(Region.USE_PREF_SIZE);
            open.getStyleClass().addAll("ts-mono", "ts-device-open");
            open.setMinWidth(Region.USE_PREF_SIZE);
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            HBox line1 = new HBox(6, markSlot, address, fresh, spacer, open);
            line1.setAlignment(Pos.CENTER_LEFT);
            second.getStyleClass().addAll("ts-caption", "ts-device-second");
            second.setMinWidth(0);
            second.setTextOverrun(OverrunStyle.ELLIPSIS);
            HBox.setHgrow(second, Priority.ALWAYS);
            gateway.getStyleClass().addAll("ts-caption", "ts-device-tag");
            gateway.setMinWidth(Region.USE_PREF_SIZE);
            change.getStyleClass().addAll("ts-caption", "ts-device-tag");
            change.setMinWidth(Region.USE_PREF_SIZE);
            HBox line2 = new HBox(6, second, gateway, change);
            line2.setAlignment(Pos.CENTER_LEFT);
            line2.setPadding(new javafx.geometry.Insets(0, 0, 0, 16));
            box = new VBox(2, line1, line2);
            box.setAlignment(Pos.CENTER_LEFT);
            box.setMinWidth(0);
            box.setMaxWidth(Double.MAX_VALUE);
            box.prefWidthProperty().bind(widthProperty().subtract(snappedLeftInset() + snappedRightInset() + 20));
            setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
        }

        @Override
        protected void updateItem(Row row, boolean empty) {
            super.updateItem(row, empty);
            setText(null);
            if (empty || row == null) {
                setGraphic(null);
                setAccessibleText(null);
                return;
            }
            Host host = row.host();
            address.setText(row.address());
            fresh.setVisible(row.fresh());
            fresh.setManaged(row.fresh());
            open.setText(host == null ? "" : ScanWords.openPortsShort(host));
            second.setText(host == null ? "" : ScanWords.secondLine(host));
            boolean isGateway = host != null && host.gateway();
            gateway.setVisible(isGateway);
            gateway.setManaged(isGateway);
            StateMark.Kind kind = switch (row.mark()) {
                case ADDED -> StateMark.Kind.ADDED;
                case REMOVED -> StateMark.Kind.REMOVED;
                case CHANGED -> StateMark.Kind.CHANGED;
                case NONE -> null;
            };
            markSlot.getChildren().setAll(kind == null ? List.of() : List.of(StateMark.of(kind)));
            String changeText = switch (row.mark()) {
                case ADDED -> "Added";
                case REMOVED -> "Gone";
                case CHANGED -> row.changes() == 1 ? "1 change" : row.changes() + " changes";
                case NONE -> "";
            };
            change.setText(changeText);
            change.setVisible(!changeText.isEmpty());
            change.setManaged(!changeText.isEmpty());
            setGraphic(box);
            setAccessibleText(describe(row));
        }
    }
}
