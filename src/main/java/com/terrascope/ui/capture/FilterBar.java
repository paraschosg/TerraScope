package com.terrascope.ui.capture;

import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.Theme;
import com.terrascope.ui.kit.Toolbars;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import javafx.geometry.Bounds;
import javafx.css.PseudoClass;
import com.terrascope.ui.kit.Theme;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The display filter bar of F4: a mono field checked as you type (valid: check and "Valid filter";
 * invalid: danger border, the message, and a danger mark under the character at fault), field-name
 * completion, Apply and Clear, and the "312 shown" count. Enter applies a valid filter.
 * Use on the JavaFX thread.
 */
final class FilterBar {

    static final String PROMPT = "Display filter, for example tls or ip.addr == 192.168.1.42";

    private final TextField field = new TextField();
    private final Region problemMark = new Region();
    private final Button apply = Buttons.compact(Buttons.secondary("Apply"));
    private final Button clear = Buttons.compact(Buttons.ghost("Clear"));
    private final Label message = new Label();
    private final Label shown = new Label();
    private final HBox bar;
    private static final PseudoClass ACTIVE = PseudoClass.getPseudoClass("active");
    private final Popup completions = new Popup();
    private final VBox completionRows = new VBox();
    private List<FilterField> offered = List.of();
    private int highlighted = -1;
    private final Function<String, Optional<FilterProblem>> check;
    private final Supplier<List<FilterField>> fields;
    private Consumer<String> onApply = f -> { };
    private String applied = "";
    private boolean valid = true;
    private boolean completing;

    FilterBar(Function<String, Optional<FilterProblem>> check, Supplier<List<FilterField>> fields) {
        this.check = check;
        this.fields = fields;
        field.getStyleClass().addAll("ts-mono", "ts-compact", "ts-display-filter");
        field.setPromptText(PROMPT);
        field.setAccessibleText("Display filter");
        field.setMinWidth(220);
        field.setPrefWidth(560);
        field.setMaxWidth(640);
        problemMark.getStyleClass().add("ts-filter-problem");
        problemMark.setManaged(false);
        problemMark.setVisible(false);
        problemMark.setMouseTransparent(true);
        StackPane fieldBox = new StackPane(field, problemMark);
        fieldBox.setAlignment(Pos.BOTTOM_LEFT);
        fieldBox.setMinWidth(220);
        fieldBox.setPrefWidth(560);
        fieldBox.setMaxWidth(640);
        HBox.setHgrow(fieldBox, Priority.ALWAYS);
        Label icon = new Label(null, Icons.of(Icon.FILTER));
        icon.setMinWidth(Region.USE_PREF_SIZE);
        message.getStyleClass().addAll("ts-caption", "ts-filter-message");
        message.setMinWidth(0);
        message.setGraphicTextGap(6);
        shown.getStyleClass().addAll("ts-caption", "ts-shown");
        shown.setMinWidth(Region.USE_PREF_SIZE);
        bar = Toolbars.ruledBar(icon, fieldBox, apply, clear, message, Toolbars.spacer(), shown);
        bar.getStyleClass().add("ts-filter-bar");
        apply.setOnAction(e -> applyTyped());
        clear.setOnAction(e -> {
            field.setText("");
            if (!applied.isEmpty()) {
                onApply.accept("");
            }
        });
        field.setOnAction(e -> applyTyped());
        field.textProperty().addListener((obs, was, now) -> {
            validate();
            if (!completing) {
                offerCompletions();
            }
        });
        field.widthProperty().addListener((obs, was, now) -> problemMarkAt(lastProblem));
        field.heightProperty().addListener((obs, was, now) -> problemMarkAt(lastProblem));
        field.focusedProperty().addListener((obs, was, now) -> {
            if (!now) {
                hideCompletions();
            }
        });
        field.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (!completions.isShowing() || offered.isEmpty()) {
                return;
            }
            switch (e.getCode()) {
                case DOWN -> {
                    highlight(Math.min(offered.size() - 1, highlighted + 1));
                    e.consume();
                }
                case UP -> {
                    highlight(Math.max(0, highlighted - 1));
                    e.consume();
                }
                case ENTER, TAB -> {
                    if (highlighted >= 0) {
                        insert(offered.get(highlighted).name());
                        e.consume();
                    } else {
                        hideCompletions();
                    }
                }
                case ESCAPE -> {
                    hideCompletions();
                    e.consume();
                }
                default -> {
                }
            }
        });
        completionRows.getStyleClass().add("ts-completions");
        completionRows.getStylesheets().addAll(Theme.stylesheet(), CaptureView.stylesheet());
        completionRows.setFocusTraversable(false);
        completions.getContent().add(completionRows);
        completions.setAutoHide(true);
        completions.setAutoFix(true);
        completions.setHideOnEscape(true);
        validate();
    }

    private FilterProblem lastProblem;

    Node node() {
        return bar;
    }

    TextField field() {
        return field;
    }

    void setOnApply(Consumer<String> handler) {
        onApply = handler;
    }

    String applied() {
        return applied;
    }

    String text() {
        return field.getText() == null ? "" : field.getText().trim();
    }

    boolean valid() {
        return valid;
    }

    /** The filter now in force (after the view switched). */
    void setApplied(String filter) {
        applied = filter == null ? "" : filter.trim();
        validate();
    }

    void setText(String text) {
        completing = true;
        try {
            field.setText(text);
            field.positionCaret(text.length());
        } finally {
            completing = false;
        }
    }

    void setShown(String text) {
        shown.setText(text);
    }

    void focus() {
        field.requestFocus();
        field.selectAll();
    }

    void setDisable(boolean disabled) {
        field.setDisable(disabled);
        validate();
    }

    private void applyTyped() {
        if (valid && !text().equals(applied) && !field.isDisabled()) {
            hideCompletions();
            onApply.accept(text());
        }
    }

    private void validate() {
        String text = text();
        Optional<FilterProblem> problem = text.isEmpty() ? Optional.empty() : check.apply(text);
        valid = problem.isEmpty();
        lastProblem = problem.orElse(null);
        field.pseudoClassStateChanged(FormField.INVALID, !valid);
        field.pseudoClassStateChanged(FormField.VALID, valid && !text.isEmpty());
        message.getStyleClass().removeAll("ts-error", "ts-ok");
        if (!valid) {
            FilterProblem p = problem.get();
            message.getStyleClass().add("ts-error");
            message.setGraphic(Icons.of(Icon.ALERT_CIRCLE));
            message.setText(p.message() + (p.position() >= 0 ? " (character " + (p.position() + 1) + ")" : ""));
            field.setAccessibleHelp(message.getText());
        } else if (!text.isEmpty()) {
            message.getStyleClass().add("ts-ok");
            message.setGraphic(Icons.of(Icon.CHECK));
            message.setText(text.equals(applied) ? "Valid filter, applied" : "Valid filter");
            field.setAccessibleHelp(message.getText());
        } else {
            message.setGraphic(null);
            message.setText("");
            field.setAccessibleHelp(null);
        }
        problemMarkAt(lastProblem);
        apply.setDisable(!valid || text.equals(applied) || field.isDisabled());
        clear.setDisable((text.isEmpty() && applied.isEmpty()) || field.isDisabled());
    }

    /** A 2 px danger bar under the character the filter trips over, when it is in sight. */
    private void problemMarkAt(FilterProblem problem) {
        if (problem == null || problem.position() < 0) {
            problemMark.setVisible(false);
            return;
        }
        double glyph = Tables.glyphWidth(Theme.mono(13));
        double x = 10 + glyph * Math.min(problem.position(), Math.max(0, text().length()));
        double width = Math.max(glyph, 6);
        boolean fits = x + width < field.getWidth() - 8 || field.getWidth() <= 0;
        problemMark.setVisible(fits);
        double height = field.getHeight() > 0 ? field.getHeight() : 28;
        problemMark.resizeRelocate(x, height - 7, width, 2);
    }

    private void offerCompletions() {
        if (!field.isFocused()) {
            return;
        }
        String text = field.getText() == null ? "" : field.getText();
        int caret = field.getCaretPosition();
        offered = CaptureText.complete(fields.get(), CaptureText.completionToken(text, caret));
        if (offered.isEmpty()) {
            hideCompletions();
            return;
        }
        completionRows.getChildren().clear();
        for (FilterField f : offered) {
            Label name = new Label(f.name());
            name.getStyleClass().add("ts-mono");
            name.setMinWidth(Region.USE_PREF_SIZE);
            Label description = new Label(f.description());
            description.getStyleClass().add("ts-caption");
            HBox row = new HBox(12, name, description);
            row.getStyleClass().add("ts-completion");
            row.setAlignment(Pos.CENTER_LEFT);
            row.setOnMouseClicked(e -> insert(f.name()));
            completionRows.getChildren().add(row);
        }
        highlighted = -1;
        if (!completions.isShowing() && field.getScene() != null && field.getScene().getWindow() != null) {
            Bounds bounds = field.localToScreen(field.getBoundsInLocal());
            if (bounds != null) {
                completions.show(field, bounds.getMinX(), bounds.getMaxY() + 2);
            }
        }
    }

    /** The field names offered now; empty when the list is closed. */
    List<FilterField> offered() {
        return completions.isShowing() ? offered : List.of();
    }

    private void highlight(int index) {
        highlighted = index;
        for (int i = 0; i < completionRows.getChildren().size(); i++) {
            completionRows.getChildren().get(i).pseudoClassStateChanged(ACTIVE, i == index);
        }
    }

    private void hideCompletions() {
        completions.hide();
        offered = List.of();
        highlighted = -1;
    }

    private void insert(String name) {
        String text = field.getText() == null ? "" : field.getText();
        int caret = field.getCaretPosition();
        String next = CaptureText.insertCompletion(text, caret, name);
        int newCaret = caret + (next.length() - text.length());
        completing = true;
        try {
            field.setText(next);
            field.positionCaret(newCaret);
        } finally {
            completing = false;
        }
        field.requestFocus();
    }
}
