package com.terrascope.ui.history;

import com.terrascope.ui.kit.Theme;
import com.terrascope.ui.kit.Tips;
import javafx.scene.control.TableCell;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Search matches set in Semibold, never coloured (DESIGN §F7): the pieces of a text and a table
 * cell that draws them. Matching ignores case.
 */
public final class Highlight {

    /** A piece of text; {@code match} = part of what was searched for. */
    public record Segment(String text, boolean match) {
    }

    private Highlight() {
    }

    /** Splits {@code text} around every occurrence of {@code query}; one plain segment when nothing matches. */
    public static List<Segment> segments(String text, String query) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        String wanted = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (wanted.isEmpty()) {
            return List.of(new Segment(text, false));
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.length() != text.length()) {
            return List.of(new Segment(text, false));
        }
        List<Segment> out = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int at = lower.indexOf(wanted, from);
            if (at < 0) {
                out.add(new Segment(text.substring(from), false));
                break;
            }
            if (at > from) {
                out.add(new Segment(text.substring(from, at), false));
            }
            out.add(new Segment(text.substring(at, at + wanted.length()), true));
            from = at + wanted.length();
        }
        return List.copyOf(out);
    }

    public static boolean matches(String text, String query) {
        return segments(text, query).stream().anyMatch(Segment::match);
    }

    /**
     * A table cell that shows its text with the matches of {@code query} in Semibold (Consolas Bold
     * for mono cells). Without a match it is an ordinary cell with ellipsis.
     */
    public static <S> TableCell<S, String> cell(Supplier<String> query, boolean mono) {
        return new TableCell<>() {
            private final TextFlow flow = new TextFlow();

            {
                Rectangle clip = new Rectangle();
                clip.widthProperty().bind(widthProperty());
                clip.heightProperty().bind(heightProperty());
                setClip(clip);
                flow.setMaxHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
                flow.setMinWidth(0);
                flow.setPrefWidth(javafx.scene.layout.Region.USE_COMPUTED_SIZE);
                setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                Tips.install(this, null);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                List<Segment> pieces = segments(item, query.get());
                if (pieces.stream().noneMatch(Segment::match)) {
                    setGraphic(null);
                    setText(item);
                    return;
                }
                setText(null);
                flow.getChildren().clear();
                for (Segment piece : pieces) {
                    Text text = new Text(piece.text());
                    text.getStyleClass().add("ts-history-flow-text");
                    if (mono) {
                        text.setFont(Font.font(Theme.MONO, piece.match() ? FontWeight.BOLD : FontWeight.NORMAL, 12));
                    } else {
                        text.setFont(Font.font(piece.match() ? Theme.SEMIBOLD : Theme.REGULAR, 13));
                    }
                    flow.getChildren().add(text);
                }
                setGraphic(flow);
                Tips.install(this, item);
            }
        };
    }
}
