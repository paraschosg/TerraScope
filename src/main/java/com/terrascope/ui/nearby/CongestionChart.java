package com.terrascope.ui.nearby;

import com.terrascope.model.wifi.WifiBand;
import com.terrascope.ui.kit.Palette;
import com.terrascope.ui.kit.Theme;
import javafx.geometry.VPos;
import javafx.scene.AccessibleRole;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

import java.util.List;

/**
 * Channel congestion of one band as horizontal bars (DESIGN B5: horizontal bars only): one row
 * per channel, the bar as long as the channel is crowded, in the band's ink; the channel number on
 * the left, the networks on it and the words "your network" and "least crowded" on the right, so
 * nothing depends on colour. On 2.4 GHz every channel 1-13 is shown, on 5 and 6 GHz the channels
 * in use plus the recommended one. Use on the JavaFX thread.
 */
final class CongestionChart extends Region {

    static final double ROW = 14;
    static final double GAP = 2;
    private static final double LABEL_WIDTH = 46;
    private static final double NOTE_WIDTH = 168;
    private static final double BAR_HEIGHT = 8;

    private final Canvas canvas = new Canvas();
    private List<ChannelCongestion.Channel> rows = List.of();
    private ChannelCongestion.Picture picture;

    CongestionChart() {
        getStyleClass().add("ts-nearby-chart");
        getChildren().add(canvas);
        setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        setMinHeight(0);
    }

    void show(ChannelCongestion.Picture next) {
        picture = next;
        rows = shownRows(next);
        setPrefHeight(rows.size() * (ROW + GAP));
        StringBuilder text = new StringBuilder("Channel congestion on " + next.band().label() + ": ");
        text.append(ChannelCongestion.recommendation(next));
        setAccessibleText(text.toString());
        requestLayout();
        draw();
    }

    /** The channels a band shows. */
    static List<ChannelCongestion.Channel> shownRows(ChannelCongestion.Picture picture) {
        if (picture.band() == WifiBand.GHZ_2_4) {
            return picture.channels();
        }
        return picture.channels().stream().filter(c -> c.networks() > 0 || c.score() > 0.01 || c.own()
                || c.number() == picture.quietest()).toList();
    }

    List<ChannelCongestion.Channel> rows() {
        return rows;
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        draw();
    }

    @Override
    protected double computePrefWidth(double height) {
        return 420;
    }

    private void draw() {
        GraphicsContext g = canvas.getGraphicsContext2D();
        double width = canvas.getWidth();
        g.clearRect(0, 0, width, canvas.getHeight());
        if (picture == null || rows.isEmpty()) {
            return;
        }
        double max = Math.max(1, picture.maxScore());
        double trackWidth = Math.max(40, width - LABEL_WIDTH - NOTE_WIDTH - 16);
        Font mono = Theme.mono(11);
        Font words = Font.font(Theme.REGULAR, 12);
        Font strong = Font.font(Theme.SEMIBOLD, 12);
        g.setTextBaseline(VPos.CENTER);
        double y = 0;
        for (ChannelCongestion.Channel channel : rows) {
            double middle = y + ROW / 2;
            boolean quietest = channel.number() == picture.quietest();
            g.setFont(mono);
            g.setTextAlign(TextAlignment.RIGHT);
            g.setFill(Palette.TEXT);
            g.fillText("ch " + channel.number(), LABEL_WIDTH - 8, middle);
            g.setFill(Palette.N100);
            g.fillRoundRect(LABEL_WIDTH, middle - BAR_HEIGHT / 2, trackWidth, BAR_HEIGHT, 4, 4);
            double length = channel.score() <= 0 ? 0 : Math.max(3, trackWidth * channel.score() / max);
            g.setFill(Palette.ink(picture.band()));
            g.fillRoundRect(LABEL_WIDTH, middle - BAR_HEIGHT / 2, length, BAR_HEIGHT, 4, 4);
            if (channel.own()) {
                g.setStroke(Palette.ACCENT_MARK);
                g.setLineWidth(2);
                g.strokeRect(LABEL_WIDTH - 1, middle - BAR_HEIGHT / 2 - 2, trackWidth + 2, BAR_HEIGHT + 4);
            }
            g.setTextAlign(TextAlignment.LEFT);
            double x = LABEL_WIDTH + trackWidth + 10;
            String note = note(channel, quietest);
            g.setFont(channel.own() || quietest ? strong : words);
            g.setFill(channel.own() || quietest ? Palette.TEXT : Palette.TEXT_SECONDARY);
            g.fillText(note, x, middle);
            y += ROW + GAP;
        }
    }

    /** "2 networks · your network", "least crowded", "—". */
    static String note(ChannelCongestion.Channel channel, boolean quietest) {
        StringBuilder text = new StringBuilder();
        if (channel.networks() > 0) {
            text.append(channel.networks()).append(channel.networks() == 1 ? " network" : " networks");
        }
        if (channel.own()) {
            text.append(text.isEmpty() ? "" : " · ").append("your network");
        }
        if (quietest) {
            text.append(text.isEmpty() ? "" : " · ").append("least crowded");
        }
        return text.isEmpty() ? "—" : text.toString();
    }
}
