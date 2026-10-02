package com.terrascope.ui.kit;

import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * A {@code ts-card} (DESIGN §E): surface, 1 px border, radius 8, padding 16, no shadow; heading in
 * {@code ts-section} with optional actions on the right; the body is a {@link StatePane}, so a card
 * can show loading, empty and error by itself:
 *
 * <pre>
 *   Card talkers = new Card("Top talkers");
 *   talkers.body().load(() -&gt; insights.summary(period), this::fillTalkers, "Loading talkers");
 * </pre>
 *
 * {@link #setOnOpen} makes the whole card clickable (hover border-strong + e1, Enter and Space,
 * focus ring). Create and use on the JavaFX thread.
 */
public class Card extends VBox {

    private final Label title = new Label();
    private final HBox actions = new HBox(8);
    private final HBox header;
    private final StatePane body = new StatePane();
    private Runnable onOpen;

    public Card() {
        this(null);
    }

    public Card(String title) {
        getStyleClass().add("ts-card");
        this.title.getStyleClass().add("ts-section");
        this.title.setMinWidth(0);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        actions.setAlignment(Pos.CENTER_RIGHT);
        header = new HBox(this.title, spacer, actions);
        header.getStyleClass().add("ts-card-header");
        body.getStyleClass().add("ts-card-body");
        body.setAlignment(Pos.TOP_LEFT);
        VBox.setVgrow(body, Priority.ALWAYS);
        getChildren().addAll(header, body);
        setTitle(title);
        setFillWidth(true);
    }

    public final void setTitle(String text) {
        title.setText(text);
        boolean shown = (text != null && !text.isBlank()) || !actions.getChildren().isEmpty();
        header.setManaged(shown);
        header.setVisible(shown);
    }

    /** Nodes on the right of the heading (a segmented control, a ghost button). */
    public void setActions(Node... nodes) {
        actions.getChildren().setAll(nodes);
        setTitle(title.getText());
    }

    /** Puts {@code content} in the body and shows it. */
    public void setContent(Node content) {
        body.setContent(content);
    }

    /** The body, for loading, empty and error states. */
    public StatePane body() {
        return body;
    }

    public void showLoading(String words) {
        body.showLoading(words);
    }

    public void showError(Problem problem, Runnable retry) {
        body.showError(problem, retry);
    }

    public void showEmpty(EmptyState empty) {
        body.showEmpty(empty);
    }

    public void showContent() {
        body.showContent();
    }

    /** Makes the card one big button. {@code null} turns that off. */
    public void setOnOpen(Runnable action) {
        boolean was = onOpen != null;
        onOpen = action;
        if (action != null && !was) {
            getStyleClass().add("ts-clickable");
            setFocusTraversable(true);
            setAccessibleRole(AccessibleRole.BUTTON);
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && onOpen != null) {
                    onOpen.run();
                }
            });
            setOnKeyPressed(e -> {
                if ((e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.SPACE) && onOpen != null) {
                    e.consume();
                    onOpen.run();
                }
            });
        } else if (action == null && was) {
            getStyleClass().remove("ts-clickable");
            setFocusTraversable(false);
            setAccessibleRole(AccessibleRole.NODE);
            setOnMouseClicked(null);
            setOnKeyPressed(null);
        }
        if (action != null && getAccessibleText() == null) {
            setAccessibleText(title.getText());
        }
    }
}
