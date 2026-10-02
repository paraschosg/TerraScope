package com.terrascope.ui.capture;

import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.StreamTranscript;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.shell.Dialogs;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import java.util.List;

/**
 * "Follow stream": the payload of one TCP or UDP conversation in order. What A sent is set in
 * terracotta behind a square marked "A", what B sent in slate behind a disc marked "B"; a header
 * names both ends. Text or hex. "Filter this stream" applies the conversation's display filter.
 * The transcript stops at {@link #MAX_BYTES} with a notice. Use on the JavaFX thread.
 */
final class FollowStreamDialog {

    static final int MAX_BYTES = 1 << 20;

    enum Mode {
        TEXT("Text"), HEX("Hex");

        final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    private final DialogBox box;
    private final ListView<StreamLines.Line> lines = new ListView<>();
    private final List<StreamLines.Line> text;
    private final List<StreamLines.Line> hex;

    /** A transcript cut into lines off the JavaFX thread. */
    record Prepared(StreamTranscript transcript, List<StreamLines.Line> text, List<StreamLines.Line> hex) {
        static Prepared of(StreamTranscript transcript) {
            return new Prepared(transcript, StreamLines.text(transcript), StreamLines.hex(transcript));
        }
    }

    FollowStreamDialog(Prepared prepared, Runnable filterThisStream) {
        StreamTranscript transcript = prepared.transcript();
        ConversationStat c = transcript.conversation();
        box = new DialogBox("Follow stream");
        box.getStyleClass().add("ts-stream-dialog");
        box.getStylesheets().add(CaptureView.stylesheet());
        text = prepared.text();
        hex = prepared.hex();
        long[] sent = StreamLines.bytes(transcript);

        Label summary = new Label(c.protocol().label() + " · " + Formats.plural(c.packets(), "packet", "packets")
                + " · " + Formats.bytes(sent[0] + sent[1]) + " of payload");
        summary.getStyleClass().add("ts-caption");
        HBox ends = new HBox(16,
                end(true, CaptureText.endpoint(c.addressA(), c.portA()), sent[0]),
                end(false, CaptureText.endpoint(c.addressB(), c.portB()), sent[1]));
        ends.setAlignment(Pos.CENTER_LEFT);

        SegmentedControl<Mode> mode = new SegmentedControl<>(List.of(Mode.values()), m -> m.label, Mode.TEXT);
        mode.setMaxWidth(Region.USE_PREF_SIZE);
        mode.valueProperty().addListener((obs, was, now) -> lines.getItems().setAll(now == Mode.TEXT ? text : hex));

        lines.getStyleClass().add("ts-stream");
        lines.setFixedCellSize(20);
        lines.setPrefHeight(400);
        lines.setAccessibleText("Conversation payload");
        lines.setCellFactory(l -> new LineCell());
        lines.getItems().setAll(text);
        lines.setPlaceholder(new Label("This conversation carried no payload."));

        box.content(summary, ends, mode, lines);
        if (transcript.truncated()) {
            box.content(new Banner(Tone.INFO, "Showing the first " + Formats.bytes(MAX_BYTES)
                    + " of this conversation. Save the capture and open it in another tool to see all of it."));
        }
        box.cancel("Close");
        box.confirm("Filter this stream", filterThisStream);
    }

    DialogBox box() {
        return box;
    }

    void show(Dialogs dialogs) {
        box.show(dialogs, true);
    }

    void close() {
        box.close();
    }

    boolean showing() {
        return box.showing();
    }

    int lineCount() {
        return lines.getItems().size();
    }

    private static HBox end(boolean a, String endpoint, long bytes) {
        Region mark = (a ? Glyph.SQUARE : Glyph.DISC).mark();
        mark.getStyleClass().add(a ? "ts-stream-mark-a" : "ts-stream-mark-b");
        Label word = new Label(a ? "A" : "B");
        word.getStyleClass().addAll("ts-body-strong", a ? "ts-stream-a" : "ts-stream-b");
        Label address = new Label(endpoint + " sent " + Formats.bytes(bytes));
        address.getStyleClass().add("ts-mono");
        HBox row = new HBox(6, mark, word, address);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static final class LineCell extends ListCell<StreamLines.Line> {
        private final Region markA = Glyph.SQUARE.mark();
        private final Region markB = Glyph.DISC.mark();
        private final Label who = new Label();
        private final Label words = new Label();
        private final HBox gutter = new HBox(4);
        private final HBox row = new HBox(8, gutter, words);

        LineCell() {
            markA.getStyleClass().add("ts-stream-mark-a");
            markB.getStyleClass().add("ts-stream-mark-b");
            who.getStyleClass().add("ts-stream-who");
            gutter.setAlignment(Pos.CENTER_LEFT);
            gutter.setMinWidth(28);
            gutter.setPrefWidth(28);
            gutter.setMaxWidth(28);
            words.getStyleClass().add("ts-stream-text");
            words.setMinWidth(0);
            HBox.setHgrow(words, Priority.ALWAYS);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMinWidth(0);
            setPrefWidth(0);
        }

        @Override
        protected void updateItem(StreamLines.Line line, boolean empty) {
            super.updateItem(line, empty);
            setText(null);
            if (empty || line == null) {
                setGraphic(null);
                return;
            }
            if (line.first()) {
                who.setText(line.fromA() ? "A" : "B");
                gutter.getChildren().setAll(line.fromA() ? markA : markB, who);
            } else {
                gutter.getChildren().clear();
            }
            String side = line.fromA() ? "ts-stream-a" : "ts-stream-b";
            words.getStyleClass().removeAll("ts-stream-a", "ts-stream-b");
            words.getStyleClass().add(side);
            who.getStyleClass().removeAll("ts-stream-a", "ts-stream-b");
            who.getStyleClass().add(side);
            words.setText(line.text());
            setAccessibleText((line.fromA() ? "A: " : "B: ") + line.text());
            setGraphic(row);
        }
    }
}
