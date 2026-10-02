package com.terrascope.ui.kit;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * The centred empty state of DESIGN §E ({@code ts-empty}): 32 px icon, a headline, one sentence
 * and at most one button. Copy comes from DESIGN §J. Also the error state of a screen or card
 * ({@link #error}). No 3D. Create on the JavaFX thread.
 */
public final class EmptyState extends StackPane {

    private final FontIcon icon;
    private final Label headline;
    private final Label body;
    private final Label detail;
    private final HBox actions;

    public EmptyState(Icon icon, String headline, String body) {
        this.icon = Icons.of(icon);
        this.icon.getStyleClass().add("ts-empty-icon");
        this.headline = new Label(headline);
        this.headline.getStyleClass().addAll("ts-section", "ts-empty-headline");
        this.headline.setMinHeight(USE_PREF_SIZE);
        this.body = new Label(body);
        this.body.getStyleClass().addAll("ts-body", "ts-empty-body");
        this.body.setMinHeight(USE_PREF_SIZE);
        this.body.setManaged(body != null && !body.isBlank());
        this.body.setVisible(this.body.isManaged());
        this.detail = new Label();
        this.detail.getStyleClass().add("ts-empty-detail");
        this.detail.setMinHeight(USE_PREF_SIZE);
        this.detail.setManaged(false);
        this.detail.setVisible(false);
        this.actions = new HBox();
        this.actions.getStyleClass().add("ts-empty-actions");
        this.actions.setManaged(false);
        VBox box = new VBox(this.icon, this.headline, this.body, this.detail, this.actions);
        box.getStyleClass().add("ts-empty-box");
        box.setAlignment(Pos.CENTER);
        box.setMaxWidth(360);
        box.setFillWidth(true);
        getChildren().add(box);
        getStyleClass().add("ts-empty");
        setMinSize(0, 0);
    }

    /**
     * The error state: alert-circle in danger ink, the problem's message as headline, its advice as
     * body, the technical detail (unexpected problems only) in mono, "Try again" when {@code retry}
     * is given and "Copy details" for unexpected problems.
     */
    public static EmptyState error(Problem problem, Runnable retry) {
        EmptyState state = new EmptyState(Icon.ALERT_CIRCLE, problem.message(), problem.advice());
        state.markAsProblem();
        if (problem.unexpected()) {
            state.setDetail(problem.detail());
        }
        if (retry != null) {
            state.setAction("Try again", retry);
        }
        if (problem.unexpected()) {
            Button copy = Buttons.ghost("Copy details");
            copy.setOnAction(e -> {
                ClipboardContent content = new ClipboardContent();
                content.putString(problem.message() + "\n" + problem.detail());
                Clipboard.getSystemClipboard().setContent(content);
            });
            state.addButton(copy);
        }
        return state;
    }

    /** One secondary button; replaces an earlier action. */
    public Button setAction(String label, Runnable action) {
        return putAction(Buttons.secondary(label), action);
    }

    /** One primary button, for the empty state that is the screen's only decision ("Start scan"). */
    public Button setPrimaryAction(String label, Runnable action) {
        return putAction(Buttons.primary(label), action);
    }

    /** Shows the icon in danger ink: for states that report a failure. */
    public void markAsProblem() {
        if (!icon.getStyleClass().contains("ts-tone-danger")) {
            icon.getStyleClass().add("ts-tone-danger");
        }
    }

    /** A further button after the action (e.g. "Copy details", "Close"). */
    public void addButton(Button button) {
        actions.getChildren().add(button);
        actions.setManaged(true);
    }

    public void setHeadline(String text) {
        headline.setText(text);
    }

    public void setBody(String text) {
        body.setText(text);
        body.setManaged(text != null && !text.isBlank());
        body.setVisible(body.isManaged());
    }

    /** A technical line under the body (mono, secondary); blank hides it. */
    public void setDetail(String text) {
        detail.setText(text);
        detail.setManaged(text != null && !text.isBlank());
        detail.setVisible(detail.isManaged());
    }

    public String headline() {
        return headline.getText();
    }

    private Button putAction(Button button, Runnable action) {
        button.setOnAction(e -> action.run());
        actions.getChildren().removeIf(node -> node.getProperties().containsKey(EmptyState.class));
        button.getProperties().put(EmptyState.class, Boolean.TRUE);
        actions.getChildren().addFirst(button);
        actions.setManaged(true);
        return button;
    }
}
