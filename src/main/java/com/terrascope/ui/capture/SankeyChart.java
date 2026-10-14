package com.terrascope.ui.capture;

import com.terrascope.model.system.SystemUnits;
import com.terrascope.ui.kit.Palette;
import com.terrascope.ui.kit.Theme;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A three-column Sankey diagram of a {@link FlowModel.Flows}: devices, services, destinations, with
 * bands as wide as the bytes that flowed. Services carry the categorical colours in fixed order
 * ("Other" grey); bands take their service's colour, translucent; devices and destinations are
 * neutral. Labels sit beside their nodes (name and size). Hovering a band or node highlights it and
 * tells its size. JavaFX thread only.
 */
final class SankeyChart extends Region {

    static final double NODE_WIDTH = 10;
    static final double NODE_GAP = 8;
    static final double LABEL_SPACE = 190;
    static final double TOP = 8;
    /** The least height of a node, so its label has room. */
    static final double MIN_NODE = 14;

    private record Box(FlowModel.Node node, double x, double y, double h) {
        boolean contains(double px, double py) {
            return px >= x - 2 && px <= x + NODE_WIDTH + 2 && py >= y && py <= y + h;
        }
    }

    private record Band(FlowModel.Link link, double x0, double y0, double x1, double y1, double width, Color color) {
    }

    private final Canvas canvas = new Canvas();
    private final Label tooltip = new Label();
    private FlowModel.Flows flows = new FlowModel.Flows(List.of(), List.of(), List.of(), List.of(), 0);
    private final List<Box> boxes = new ArrayList<>();
    private final List<Band> bands = new ArrayList<>();
    private Object hovered;

    SankeyChart() {
        getStyleClass().add("ts-capture-sankey");
        tooltip.getStyleClass().add("ts-capture-sankey-tip");
        tooltip.setVisible(false);
        tooltip.setManaged(false);
        tooltip.setMouseTransparent(true);
        getChildren().addAll(canvas, tooltip);
        setOnMouseMoved(e -> hover(e.getX(), e.getY()));
        setOnMouseExited(e -> {
            hovered = null;
            tooltip.setVisible(false);
            draw();
        });
        setMinSize(400, 240);
    }

    void show(FlowModel.Flows data) {
        flows = data;
        hovered = null;
        tooltip.setVisible(false);
        setAccessibleText(data.empty() ? "No traffic to show"
                : "Traffic flows: " + data.sources().size() + " devices, " + data.services().size() + " services, "
                + data.destinations().size() + " destinations, " + SystemUnits.bytes(data.bytes()) + " in all");
        draw();
    }

    /** The colour of a service, by its position (categorical order; "Other" grey). */
    Color serviceColor(String service) {
        if (service.equals(FlowModel.OTHER)) {
            return Palette.VIZ_8;
        }
        int index = 0;
        for (FlowModel.Node n : flows.services()) {
            if (n.name().equals(service)) {
                break;
            }
            if (!n.name().equals(FlowModel.OTHER)) {
                index++;
            }
        }
        List<Color> colours = Palette.CATEGORICAL;
        return colours.get(Math.min(index, colours.size() - 2));
    }

    @Override
    protected void layoutChildren() {
        double w = snapSizeX(getWidth());
        double h = snapSizeY(getHeight());
        if (canvas.getWidth() != w || canvas.getHeight() != h) {
            canvas.setWidth(w);
            canvas.setHeight(h);
            draw();
        }
        if (tooltip.isVisible()) {
            tooltip.autosize();
        }
    }

    private void draw() {
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        boxes.clear();
        bands.clear();
        if (w <= 0 || h <= 0 || flows.empty()) {
            return;
        }
        double left = LABEL_SPACE;
        double right = w - LABEL_SPACE - NODE_WIDTH;
        double middle = (left + right) / 2;
        Map<String, Box> sourceBoxes = column(flows.sources(), left, h);
        Map<String, Box> serviceBoxes = column(flows.services(), middle, h);
        Map<String, Box> destinationBoxes = column(flows.destinations(), right, h);

        // Bands, stacked inside each node in link order.
        Map<String, Double> outUsed = new HashMap<>();
        Map<String, Double> inUsed = new HashMap<>();
        double scale = scale(h);
        for (FlowModel.Link link : flows.links()) {
            boolean first = link.from() == FlowModel.Column.SOURCE;
            Box from = (first ? sourceBoxes : serviceBoxes).get(link.source());
            Box to = (first ? serviceBoxes : destinationBoxes).get(link.target());
            if (from == null || to == null) {
                continue;
            }
            double width = Math.max(1, link.bytes() * scale);
            String outKey = (first ? "s:" : "v:") + link.source();
            String inKey = (first ? "v:" : "d:") + link.target();
            double y0 = from.y() + outUsed.getOrDefault(outKey, 0.0) + width / 2;
            double y1 = to.y() + inUsed.getOrDefault(inKey, 0.0) + width / 2;
            outUsed.merge(outKey, width, Double::sum);
            inUsed.merge(inKey, width, Double::sum);
            Color colour = serviceColor(first ? link.target() : link.source());
            bands.add(new Band(link, from.x() + NODE_WIDTH, y0, to.x(), y1, width, colour));
        }
        for (Band b : bands) {
            boolean lit = hovered == null || hovered == b.link() || hovered instanceof FlowModel.Node n
                    && (b.link().source().equals(n.name()) || b.link().target().equals(n.name()));
            g.setStroke(b.color().deriveColor(0, 1, 1, lit ? (hovered == null ? 0.38 : 0.62) : 0.08));
            g.setLineWidth(b.width());
            g.setLineCap(javafx.scene.shape.StrokeLineCap.BUTT);
            double cx = (b.x0() + b.x1()) / 2;
            g.beginPath();
            g.moveTo(b.x0(), b.y0());
            g.bezierCurveTo(cx, b.y0(), cx, b.y1(), b.x1(), b.y1());
            g.stroke();
        }
        // Nodes and their labels.
        Font name = Font.font(Theme.REGULAR, 12);
        Font size = Theme.mono(11);
        for (Box box : boxes) {
            FlowModel.Node n = box.node();
            Color fill = n.column() == FlowModel.Column.SERVICE ? serviceColor(n.name()) : Palette.N700;
            g.setFill(fill);
            g.fillRoundRect(box.x(), box.y(), NODE_WIDTH, box.h(), 3, 3);
            boolean leftSide = n.column() == FlowModel.Column.SOURCE;
            double tx = leftSide ? box.x() - 8 : box.x() + NODE_WIDTH + 8;
            g.setTextAlign(leftSide ? TextAlignment.RIGHT : TextAlignment.LEFT);
            g.setTextBaseline(VPos.CENTER);
            double cy = box.y() + box.h() / 2;
            g.setFill(Palette.TEXT);
            g.setFont(name);
            String label = fit(n.name(), name, n.column() == FlowModel.Column.SERVICE ? 110 : LABEL_SPACE - 20);
            if (box.h() >= 26) {
                g.fillText(label, tx, cy - 7);
                g.setFont(size);
                g.setFill(Palette.TEXT_SECONDARY);
                g.fillText(SystemUnits.bytes(n.bytes()), tx, cy + 8);
            } else {
                g.fillText(label, tx, cy);
            }
        }
        // Column headings.
        g.setFont(Font.font(Theme.SEMIBOLD, 11));
        g.setFill(Palette.TEXT_SECONDARY);
        g.setTextBaseline(VPos.TOP);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText("DEVICES", left + NODE_WIDTH, 0);
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText("SERVICES", middle + NODE_WIDTH / 2, 0);
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText("DESTINATIONS", right, 0);
    }

    /**
     * Bytes to pixels so every column fits, with each node at least {@link #MIN_NODE} high: the
     * largest scale at which the fullest column still fits (found by halving).
     */
    private double scale(double height) {
        double low = 0;
        double high = Math.max(0, height - TOP - 16) / Math.max(1, flows.bytes());
        for (int i = 0; i < 40; i++) {
            double mid = (low + high) / 2;
            if (fits(mid, height)) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return low;
    }

    private boolean fits(double scale, double height) {
        for (List<FlowModel.Node> column : List.of(flows.sources(), flows.services(), flows.destinations())) {
            double used = TOP + 16;
            for (FlowModel.Node n : column) {
                used += Math.max(MIN_NODE, n.bytes() * scale) + NODE_GAP;
            }
            if (used - NODE_GAP > height) {
                return false;
            }
        }
        return true;
    }

    private Map<String, Box> column(List<FlowModel.Node> nodes, double x, double height) {
        Map<String, Box> out = new HashMap<>();
        double scale = scale(height);
        double y = TOP + 16;
        for (FlowModel.Node n : nodes) {
            double h = Math.max(MIN_NODE, n.bytes() * scale);
            Box box = new Box(n, x, y, h);
            boxes.add(box);
            out.put(n.name(), box);
            y += h + NODE_GAP;
        }
        return out;
    }

    private void hover(double x, double y) {
        Object found = null;
        String text = null;
        for (Box b : boxes) {
            if (b.contains(x, y)) {
                found = b.node();
                double share = flows.bytes() == 0 ? 0 : 100.0 * b.node().bytes() / flows.bytes();
                text = b.node().name() + "\n" + SystemUnits.bytes(b.node().bytes())
                        + String.format(java.util.Locale.ROOT, " (%.0f %% of the traffic)", share);
                break;
            }
        }
        if (found == null) {
            for (Band b : bands) {
                double t = (x - b.x0()) / Math.max(1, b.x1() - b.x0());
                if (t < 0 || t > 1) {
                    continue;
                }
                double u = 1 - t;
                double by = u * u * u * b.y0() + 3 * u * u * t * b.y0() + 3 * u * t * t * b.y1() + t * t * t * b.y1();
                if (Math.abs(y - by) <= Math.max(3, b.width() / 2)) {
                    found = b.link();
                    text = b.link().source() + " → " + b.link().target() + "\n" + SystemUnits.bytes(b.link().bytes());
                    break;
                }
            }
        }
        hovered = found;
        if (text == null) {
            tooltip.setVisible(false);
        } else {
            tooltip.setText(text);
            tooltip.setVisible(true);
            tooltip.autosize();
            double tx = x + 14 + tooltip.getWidth() > getWidth() ? x - 14 - tooltip.getWidth() : x + 14;
            tooltip.relocate(Math.max(0, tx), Math.max(0, y - tooltip.getHeight() - 6));
        }
        draw();
    }

    private static String fit(String text, Font font, double width) {
        Text probe = new Text(text);
        probe.setFont(font);
        if (probe.getLayoutBounds().getWidth() <= width) {
            return text;
        }
        String t = text;
        while (t.length() > 3) {
            t = t.substring(0, t.length() - 1);
            probe.setText(t + "…");
            if (probe.getLayoutBounds().getWidth() <= width) {
                return t + "…";
            }
        }
        return t;
    }

    // For tests -----------------------------------------------------------------------------------

    int boxCount() {
        return boxes.size();
    }

    int bandCount() {
        return bands.size();
    }
}
