package com.terrascope.ui.capture;

import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.InterfaceActivity;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Palette;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.Tone;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The capture screen before a capture (F4, padding 24): the connections with their live activity,
 * the one carrying the default route first; an optional capture filter; Start capture and Open
 * capture…. Without the capture driver: "Packet capture needs Npcap" with Check again; opening a
 * file still works. Use on the JavaFX thread.
 */
final class StartPage {

    static final String HEADLINE = "Nothing captured yet";
    static final String BODY = "Choose a connection and start a capture, or open a capture file.";
    static final String NO_DRIVER_HEADLINE = "Packet capture needs Npcap";
    static final String NO_DRIVER_BODY = "Npcap is a free driver that lets apps read network traffic. "
            + "Install it, then come back.";
    static final String FILTER_HELP = "Optional. Only matching packets are kept, for example tcp port 443 "
            + "or host 192.168.1.10.";
    private static final int HISTORY = 30;

    private final ListView<CaptureInterface> list = new ListView<>();
    private final TextField filterField = new TextField();
    private final FormField filterForm = new FormField("Capture filter", filterField);
    private final Button start = Buttons.withIcon(Buttons.primary("Start capture"), Icon.PLAY);
    private final Button open = Buttons.withIcon(Buttons.secondary("Open capture…"), Icon.FOLDER);
    private final StatePane connections = new StatePane();
    private final VBox column;
    private final VBox pending = new VBox();
    private final VBox header;
    private final Label listLabel = new Label("CONNECTION");
    private final ScrollPane root;
    private final StackPane centre;
    private final Map<String, double[]> history = new HashMap<>();
    private final Map<String, Double> rates = new HashMap<>();

    StartPage() {
        Label headline = new Label(HEADLINE);
        headline.getStyleClass().add("ts-title");
        Label body = new Label(BODY);
        body.getStyleClass().addAll("ts-body", "ts-secondary-text");
        body.setWrapText(true);
        body.setMinHeight(Region.USE_PREF_SIZE);

        listLabel.getStyleClass().add("ts-label");
        listLabel.setLabelFor(list);
        list.getStyleClass().addAll("ts-two-line", "ts-connections");
        list.setFixedCellSize(44);
        list.setAccessibleText("Connections");
        list.setCellFactory(l -> new ConnectionCell());
        list.setPrefHeight(4 * 44 + 6);
        list.setMinHeight(2 * 44 + 6);
        connections.setContent(list);
        VBox listBox = new VBox(4, listLabel, connections);

        filterField.getStyleClass().add("ts-mono");
        filterField.setPromptText("tcp port 443");
        filterForm.setHelp(FILTER_HELP);

        HBox buttons = new HBox(8, start, open);
        buttons.setAlignment(Pos.CENTER_LEFT);

        pending.setManaged(false);
        pending.setVisible(false);

        header = new VBox(4, headline, body);
        column = new VBox(16, header, pending, listBox, filterForm, buttons);
        column.getStyleClass().add("ts-capture-start-column");
        column.setMaxWidth(720);
        column.setMaxHeight(Region.USE_PREF_SIZE);
        column.setFillWidth(true);
        centre = new StackPane(column);
        centre.setAlignment(Pos.TOP_CENTER);
        centre.getStyleClass().add("ts-capture-start");
        root = new ScrollPane(centre);
        root.setFitToWidth(true);
        root.setFitToHeight(true);
        root.getStyleClass().add("ts-capture-start-scroll");
    }

    Node node() {
        return root;
    }

    ListView<CaptureInterface> list() {
        return list;
    }

    TextField filterField() {
        return filterField;
    }

    FormField filterForm() {
        return filterForm;
    }

    Button startButton() {
        return start;
    }

    Button openButton() {
        return open;
    }

    StatePane connections() {
        return connections;
    }

    void showLoading() {
        connections.showLoading("Looking for connections");
    }

    void showError(Problem problem, Runnable retry) {
        connections.showError(problem, retry);
    }

    /** The connections, the one carrying the default route first, then those that are up. */
    void showInterfaces(List<CaptureInterface> interfaces) {
        connections.showContent();
        CaptureInterface selected = list.getSelectionModel().getSelectedItem();
        list.getItems().setAll(ordered(interfaces));
        list.setPrefHeight(Math.min(6, Math.max(2, list.getItems().size())) * 44 + 6);
        if (selected != null && list.getItems().contains(selected)) {
            list.getSelectionModel().select(selected);
        } else if (!list.getItems().isEmpty()) {
            list.getSelectionModel().select(0);
        }
        if (list.getItems().isEmpty()) {
            connections.showEmpty(new EmptyState(Icon.WIFI_OFF, "No connections found",
                    "TerraScope found no network adapter to capture on. You can still open a capture file."));
        }
    }

    static List<CaptureInterface> ordered(List<CaptureInterface> interfaces) {
        List<CaptureInterface> sorted = new ArrayList<>(interfaces);
        sorted.sort(Comparator.comparing((CaptureInterface i) -> !i.carriesDefaultRoute())
                .thenComparing(i -> !i.up())
                .thenComparing(CaptureInterface::loopback));
        return sorted;
    }

    /** The driver is missing: the Npcap empty state with Check again; Open capture… stays. */
    void showDriverMissing(Runnable checkAgain, Runnable openFile) {
        EmptyState missing = new EmptyState(Icon.ALERT_TRIANGLE, NO_DRIVER_HEADLINE, NO_DRIVER_BODY);
        missing.setAction("Check again", checkAgain);
        Button openInstead = Buttons.withIcon(Buttons.secondary("Open capture…"), Icon.FOLDER);
        openInstead.setOnAction(e -> openFile.run());
        missing.addButton(openInstead);
        connections.showEmpty(missing);
        setStartAvailable(false);
    }

    /** Start and the capture filter only make sense with the driver. */
    void setStartAvailable(boolean available) {
        start.setVisible(available);
        start.setManaged(available);
        filterForm.setVisible(available);
        filterForm.setManaged(available);
        open.setVisible(available);
        open.setManaged(available);
        header.setVisible(available);
        header.setManaged(available);
        listLabel.setVisible(available);
        listLabel.setManaged(available);
        // Alone, the Npcap empty state sits in the middle like every other empty state.
        centre.setAlignment(available ? Pos.TOP_CENTER : Pos.CENTER);
    }

    /** A display filter that waits for the next capture (from "Filter capture" elsewhere); null hides it. */
    void setPendingFilter(String filter, Runnable clear) {
        pending.getChildren().clear();
        boolean show = filter != null && !filter.isBlank();
        if (show) {
            Banner banner = new Banner(Tone.INFO, "The display filter " + filter + " will apply to the next capture.");
            banner.setAction("Clear", clear);
            pending.getChildren().add(banner);
        }
        pending.setVisible(show);
        pending.setManaged(show);
    }

    /** Activity of the last second for each adapter; the list keeps the last half minute. */
    void updateActivity(List<InterfaceActivity> activity) {
        for (InterfaceActivity a : activity) {
            double[] values = history.computeIfAbsent(a.interfaceId(), id -> new double[HISTORY]);
            System.arraycopy(values, 1, values, 0, HISTORY - 1);
            values[HISTORY - 1] = a.packetsPerSecond();
            rates.put(a.interfaceId(), a.packetsPerSecond());
        }
        list.refresh();
    }

    static Icon icon(CaptureInterface i) {
        String words = (i.name() + " " + i.description()).toLowerCase(Locale.ROOT);
        if (i.loopback()) {
            return Icon.REPEAT;
        }
        if (words.contains("wi-fi") || words.contains("wifi") || words.contains("wireless") || words.contains("802.11")) {
            return i.up() ? Icon.WIFI : Icon.WIFI_OFF;
        }
        return Icon.LINK_2;
    }

    static String detail(CaptureInterface i) {
        StringBuilder out = new StringBuilder(i.description() == null ? "" : i.description());
        if (!i.addresses().isEmpty()) {
            out.append(out.isEmpty() ? "" : " · ").append(i.addresses().getFirst());
        }
        if (i.carriesDefaultRoute()) {
            out.append(" · reaches the internet");
        }
        return out.toString();
    }

    private final class ConnectionCell extends ListCell<CaptureInterface> {
        private final Label icon = new Label();
        private final Label name = new Label();
        private final Label detail = new Label();
        private final Canvas spark = new Canvas(64, 20);
        private final Label rate = new Label();
        private final Label state = new Label();
        private final HBox row;

        ConnectionCell() {
            name.getStyleClass().add("ts-connection-name");
            name.setMinWidth(0);
            detail.getStyleClass().addAll("ts-caption", "ts-connection-detail");
            detail.setMinWidth(0);
            VBox words = new VBox(0, name, detail);
            words.setMinWidth(0);
            words.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(words, Priority.ALWAYS);
            rate.getStyleClass().addAll("ts-mono", "ts-connection-rate");
            rate.setMinWidth(Region.USE_PREF_SIZE);
            rate.setAlignment(Pos.CENTER_RIGHT);
            rate.setPrefWidth(110);
            state.setMinWidth(Region.USE_PREF_SIZE);
            state.setPrefWidth(110);
            row = new HBox(12, icon, words, spark, rate, state);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMinWidth(0);
            setPrefWidth(0);
        }

        @Override
        protected void updateItem(CaptureInterface item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            if (empty || item == null) {
                setGraphic(null);
                return;
            }
            icon.setGraphic(Icons.of(icon(item), 20));
            name.setText(item.name());
            detail.setText(detail(item));
            com.terrascope.ui.kit.Tips.install(detail, detail.getText());
            Double pps = rates.get(item.id());
            if (!item.up()) {
                StateMark.update(state, StateMark.Kind.OFF, "Not connected");
                rate.setText("");
            } else if (pps == null) {
                StateMark.update(state, StateMark.Kind.IDLE, "Checking");
                rate.setText("");
            } else if (Math.round(pps) > 0) { // the word agrees with the rounded rate beside it
                StateMark.update(state, StateMark.Kind.ON, "Active");
                rate.setText(Formats.packetRate(pps));
            } else {
                StateMark.update(state, StateMark.Kind.IDLE, "Quiet");
                rate.setText(Formats.packetRate(0));
            }
            state.getStyleClass().add("ts-state-label");
            drawSpark(history.get(item.id()));
            setAccessibleText(item.name() + ", " + detail.getText() + ", " + state.getText()
                    + (rate.getText().isEmpty() ? "" : ", " + rate.getText()));
            setGraphic(row);
        }

        private void drawSpark(double[] values) {
            GraphicsContext g = spark.getGraphicsContext2D();
            double w = spark.getWidth();
            double h = spark.getHeight();
            g.clearRect(0, 0, w, h);
            g.setStroke(Palette.N300);
            g.setLineWidth(1);
            g.strokeLine(0, h - 0.5, w, h - 0.5);
            if (values == null) {
                return;
            }
            double peak = 1;
            for (double v : values) {
                peak = Math.max(peak, v);
            }
            double slot = w / values.length;
            g.setFill(Palette.ACCENT_MARK);
            for (int i = 0; i < values.length; i++) {
                if (values[i] <= 0) {
                    continue;
                }
                double barHeight = Math.max(1, (h - 2) * values[i] / peak);
                g.fillRect(i * slot, h - 1 - barHeight, Math.max(1, slot - 1), barHeight);
            }
        }
    }
}
