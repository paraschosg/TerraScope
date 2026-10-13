package com.terrascope.ui.processes;

import com.terrascope.model.process.PerformanceSample;
import com.terrascope.model.system.SystemUnits;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Palette;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.TilePane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The Performance tab: the resources on the left, each with its value and a sparkline; the selected
 * one on the right with a 60-second chart, its figures, and for the processor a small chart per
 * logical processor. JavaFX thread only.
 */
final class PerformancePane extends HBox {

    static final int SECONDS = 60;
    static final double LIST_WIDTH = 260;

    enum Resource {
        CPU("Processor"), MEMORY("Memory"), DISK("Disk"), NETWORK("Network"), GPU("Graphics");

        final String title;

        Resource(String title) {
            this.title = title;
        }
    }

    private final Map<Resource, ToggleButton> buttons = new EnumMap<>(Resource.class);
    private final Map<Resource, Label> values = new EnumMap<>(Resource.class);
    private final Map<Resource, TimeChart> sparks = new EnumMap<>(Resource.class);
    private final Map<Resource, TimeChart> charts = new EnumMap<>(Resource.class);
    private final ToggleGroup group = new ToggleGroup();
    private final Label title = new Label();
    private final HBox legend = new HBox(16);
    private final StackPane chartHost = new StackPane();
    private final GridPane figures = new GridPane();
    private final TilePane cores = new TilePane(8, 8);
    private final Label coresTitle = new Label("Each logical processor");
    private final List<TimeChart> coreCharts = new ArrayList<>();
    private final List<Label> coreLabels = new ArrayList<>();
    private Resource selected = Resource.CPU;
    private PerformanceSample last;

    PerformancePane() {
        getStyleClass().add("ts-processes-performance");
        VBox list = new VBox(4);
        list.getStyleClass().add("ts-processes-resources");
        list.setMinWidth(LIST_WIDTH);
        list.setPrefWidth(LIST_WIDTH);
        list.setMaxWidth(LIST_WIDTH);
        for (Resource r : Resource.values()) {
            TimeChart spark = new TimeChart(scale(r), SECONDS, true);
            spark.setSeries(series(r));
            TimeChart chart = new TimeChart(scale(r), SECONDS, false);
            chart.setSeries(series(r));
            sparks.put(r, spark);
            charts.put(r, chart);
            Label name = new Label(r.title);
            name.getStyleClass().add("ts-body-strong");
            Label value = new Label("—");
            value.getStyleClass().add("ts-caption");
            value.setMinWidth(0);
            values.put(r, value);
            spark.setPrefHeight(22);
            spark.setMaxWidth(Double.MAX_VALUE);
            VBox content = new VBox(2, name, value, spark);
            content.setMinWidth(0);
            content.setMaxWidth(Double.MAX_VALUE);
            content.setAlignment(Pos.CENTER_LEFT);
            ToggleButton button = new ToggleButton();
            button.setGraphic(content);
            button.setMaxWidth(Double.MAX_VALUE);
            button.getStyleClass().add("ts-processes-resource");
            button.setToggleGroup(group);
            button.setAccessibleText(r.title);
            button.setOnAction(e -> select(r));
            buttons.put(r, button);
            list.getChildren().add(button);
        }
        buttons.get(Resource.CPU).setSelected(true);
        group.selectedToggleProperty().addListener((o, was, now) -> {
            if (now == null && was != null) {
                was.setSelected(true);
            }
        });

        title.getStyleClass().add("ts-title");
        legend.getStyleClass().add("ts-processes-legend");
        legend.setAlignment(Pos.CENTER_LEFT);
        HBox header = new HBox(24, title, legend);
        header.setAlignment(Pos.CENTER_LEFT);
        chartHost.setMinHeight(200);
        chartHost.setPrefHeight(260);
        figures.getStyleClass().add("ts-processes-figures");
        figures.setHgap(32);
        figures.setVgap(6);
        coresTitle.getStyleClass().add("ts-section");
        cores.setPrefColumns(4);
        cores.setPrefTileWidth(180);
        cores.getStyleClass().add("ts-processes-cores");
        VBox detail = new VBox(16, header, chartHost, figures, coresTitle, cores);
        detail.getStyleClass().add("ts-processes-performance-detail");
        ScrollPane scroll = new ScrollPane(detail);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("ts-processes-performance-scroll");
        HBox.setHgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(list, scroll);
        select(Resource.CPU);
    }

    private static TimeChart.Scale scale(Resource r) {
        return r == Resource.DISK || r == Resource.NETWORK ? TimeChart.Scale.BYTES_PER_SECOND : TimeChart.Scale.FRACTION;
    }

    private static List<TimeChart.Series> series(Resource r) {
        return switch (r) {
            case CPU -> List.of(new TimeChart.Series("Use", Palette.VIZ_1));
            case MEMORY -> List.of(new TimeChart.Series("In use", Palette.VIZ_1));
            case DISK -> List.of(new TimeChart.Series("Read", Palette.CHART_IN), new TimeChart.Series("Write", Palette.VIZ_1));
            case NETWORK -> List.of(new TimeChart.Series("Received", Palette.CHART_IN),
                    new TimeChart.Series("Sent", Palette.VIZ_1));
            case GPU -> List.of(new TimeChart.Series("Use", Palette.VIZ_1));
        };
    }

    void select(Resource resource) {
        selected = resource;
        buttons.get(resource).setSelected(true);
        title.setText(resource.title);
        chartHost.getChildren().setAll(charts.get(resource));
        legend.getChildren().clear();
        List<TimeChart.Series> lines = series(resource);
        if (lines.size() > 1) {
            for (TimeChart.Series s : lines) {
                Rectangle swatch = new Rectangle(14, 3, s.color());
                swatch.setArcWidth(3);
                swatch.setArcHeight(3);
                Label label = new Label(s.label(), swatch);
                label.getStyleClass().add("ts-caption");
                legend.getChildren().add(label);
            }
        }
        boolean cpu = resource == Resource.CPU;
        cores.setVisible(cpu);
        cores.setManaged(cpu);
        coresTitle.setVisible(cpu);
        coresTitle.setManaged(cpu);
        showFigures();
    }

    void push(PerformanceSample p) {
        last = p;
        double disk = p.diskKnown() ? 1 : -1;
        add(Resource.CPU, p.cpu());
        add(Resource.MEMORY, p.memoryFraction());
        add(Resource.DISK, disk < 0 ? Double.NaN : p.diskReadPerSecond(), disk < 0 ? Double.NaN : p.diskWritePerSecond());
        add(Resource.NETWORK, p.networkKnown() ? p.netReceivedPerSecond() : Double.NaN,
                p.networkKnown() ? p.netSentPerSecond() : Double.NaN);
        add(Resource.GPU, p.gpuKnown() ? p.gpu() : Double.NaN);

        values.get(Resource.CPU).setText(ProcessWords.cpu(p.cpu()));
        values.get(Resource.MEMORY).setText(SystemUnits.bytes(p.memoryUsedBytes()) + " of "
                + SystemUnits.bytes(p.memoryTotalBytes()) + " (" + Formats.percent(p.memoryFraction()) + ")");
        values.get(Resource.DISK).setText(p.diskKnown() ? "Read " + ProcessWords.rate(p.diskReadPerSecond())
                + " · write " + ProcessWords.rate(p.diskWritePerSecond()) : "Not available");
        values.get(Resource.NETWORK).setText(p.networkKnown() ? "In " + ProcessWords.rate(p.netReceivedPerSecond())
                + " · out " + ProcessWords.rate(p.netSentPerSecond()) : "Not available");
        values.get(Resource.GPU).setText(p.gpuKnown() ? ProcessWords.cpu(p.gpu()) : "Not available");
        buttons.get(Resource.GPU).setDisable(!p.gpuKnown());

        updateCores(p.cores());
        showFigures();
    }

    private void add(Resource r, double... sample) {
        sparks.get(r).push(sample);
        charts.get(r).push(sample);
    }

    private void updateCores(List<Double> use) {
        while (coreCharts.size() < use.size()) {
            int index = coreCharts.size();
            TimeChart chart = new TimeChart(TimeChart.Scale.FRACTION, SECONDS, true);
            chart.setSeries(List.of(new TimeChart.Series("Use", Palette.VIZ_1)));
            chart.setPrefHeight(40);
            Label label = new Label();
            label.getStyleClass().add("ts-caption");
            coreLabels.add(label);
            coreCharts.add(chart);
            VBox tile = new VBox(4, label, chart);
            tile.getStyleClass().add("ts-processes-core");
            tile.setAccessibleText("Logical processor " + index);
            cores.getChildren().add(tile);
        }
        for (int i = 0; i < use.size(); i++) {
            coreCharts.get(i).push(use.get(i));
            coreLabels.get(i).setText("Processor " + i + " · " + ProcessWords.cpu(use.get(i)));
        }
    }

    private void showFigures() {
        figures.getChildren().clear();
        if (last == null) {
            return;
        }
        PerformanceSample p = last;
        List<String[]> rows = switch (selected) {
            case CPU -> List.of(
                    new String[]{"Use", ProcessWords.cpu(p.cpu())},
                    new String[]{"Logical processors", Integer.toString(p.cores().size())},
                    new String[]{"Processes", Formats.count(p.processes())},
                    new String[]{"Threads", Formats.count(p.threads())},
                    new String[]{"Handles", Formats.count(p.handles())},
                    new String[]{"Up for", SystemUnits.duration(p.uptime())});
            case MEMORY -> List.of(
                    new String[]{"In use", SystemUnits.bytes(p.memoryUsedBytes()) + " (" + Formats.percent(p.memoryFraction()) + ")"},
                    new String[]{"Available", SystemUnits.bytes(p.memoryTotalBytes() - p.memoryUsedBytes())},
                    new String[]{"Total", SystemUnits.bytes(p.memoryTotalBytes())},
                    new String[]{"File cache", SystemUnits.bytes(p.memoryCachedBytes())},
                    new String[]{"Committed", SystemUnits.bytes(p.commitUsedBytes()) + " of " + SystemUnits.bytes(p.commitLimitBytes())
                            + " (" + Formats.percent(p.commitFraction()) + ")"});
            case DISK -> List.of(
                    new String[]{"Read", p.diskKnown() ? ProcessWords.rate(p.diskReadPerSecond()) : "—"},
                    new String[]{"Write", p.diskKnown() ? ProcessWords.rate(p.diskWritePerSecond()) : "—"},
                    new String[]{"Active time", p.diskActive() < 0 ? "—" : Formats.percent(p.diskActive())});
            case NETWORK -> List.of(
                    new String[]{"Received", p.networkKnown() ? ProcessWords.rate(p.netReceivedPerSecond()) : "—"},
                    new String[]{"Sent", p.networkKnown() ? ProcessWords.rate(p.netSentPerSecond()) : "—"},
                    new String[]{"Adapters", "All network adapters together"});
            case GPU -> List.of(
                    new String[]{"Use", p.gpuKnown() ? ProcessWords.cpu(p.gpu()) : "—"},
                    new String[]{"Measured as", "The busiest graphics engine (3D, video, copy …)"});
        };
        int column = 0;
        int row = 0;
        for (String[] pair : rows) {
            Label label = new Label(pair[0]);
            label.getStyleClass().add("ts-caption");
            Label value = new Label(pair[1]);
            value.getStyleClass().add("ts-body-strong");
            value.setMinWidth(Region.USE_PREF_SIZE);
            figures.add(new VBox(2, label, value), column, row);
            column++;
            if (column == 3) {
                column = 0;
                row++;
            }
        }
    }

    // For tests -------------------------------------------------------------------------------

    Resource selected() {
        return selected;
    }

    int samples(Resource r) {
        return charts.get(r).samples();
    }

    int coreCount() {
        return coreCharts.size();
    }

    String valueText(Resource r) {
        return values.get(r).getText();
    }

    List<String> figureTexts() {
        List<String> out = new ArrayList<>();
        figures.getChildren().forEach(n -> {
            VBox box = (VBox) n;
            out.add(((Label) box.getChildren().get(0)).getText() + ": " + ((Label) box.getChildren().get(1)).getText());
        });
        return out;
    }
}
