package com.terrascope.ui.auth;

import com.terrascope.model.account.PasswordStrength;
import com.terrascope.service.AccountService;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The password meter of DESIGN §F1: four segments (n200, filled n700) with the word ("Too short",
 * "Weak", "Fair", "Strong") and, below, the problems of the candidate in words. Fed from
 * {@link AccountService#passwordStrength} and {@link AccountService#passwordProblems}, which never
 * block. Use on the JavaFX thread.
 */
public final class StrengthMeter extends VBox {

    static final int SEGMENTS = 4;

    private final List<Region> segments = new ArrayList<>();
    private final Label word = new Label();
    private final VBox problems = new VBox(2);
    private PasswordStrength strength;
    private List<String> problemTexts = List.of();

    public StrengthMeter() {
        getStyleClass().add("ts-strength");
        HBox bar = new HBox(4);
        bar.getStyleClass().add("ts-strength-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        for (int i = 0; i < SEGMENTS; i++) {
            Region segment = new Region();
            segment.getStyleClass().add("ts-strength-segment");
            HBox.setHgrow(segment, Priority.ALWAYS);
            segment.setMaxWidth(Double.MAX_VALUE);
            segment.setPrefWidth(0);
            segments.add(segment);
            bar.getChildren().add(segment);
        }
        word.getStyleClass().addAll("ts-caption", "ts-strength-word");
        word.setMinWidth(Region.USE_PREF_SIZE);
        HBox line = new HBox(8, bar, word);
        line.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(bar, Priority.ALWAYS);
        getChildren().addAll(line, problems);
        setSpacing(4);
        update(null, List.of());
    }

    /** Reads the candidate through the service; does not wipe it. */
    public void update(AccountService accounts, char[] candidate) {
        if (candidate.length == 0) {
            update(null, List.of());
        } else {
            update(accounts.passwordStrength(candidate), accounts.passwordProblems(candidate));
        }
    }

    /** {@code strength == null}: nothing typed yet, all segments empty, no word. */
    public void update(PasswordStrength strength, List<String> problemTexts) {
        this.strength = strength;
        this.problemTexts = List.copyOf(problemTexts);
        int filled = filledSegments(strength);
        for (int i = 0; i < SEGMENTS; i++) {
            Region segment = segments.get(i);
            segment.getStyleClass().remove("ts-filled");
            if (i < filled) {
                segment.getStyleClass().add("ts-filled");
            }
        }
        word.setText(strength == null ? "" : strength.label());
        problems.getChildren().clear();
        for (String text : problemTexts) {
            Label line = new Label(text);
            line.getStyleClass().add("ts-caption");
            line.setWrapText(true);
            line.setMinHeight(Region.USE_PREF_SIZE);
            problems.getChildren().add(line);
        }
        problems.setManaged(!problemTexts.isEmpty());
        problems.setVisible(!problemTexts.isEmpty());
        setAccessibleText(strength == null ? "Password strength" : "Password strength: " + strength.label()
                + (problemTexts.isEmpty() ? "" : ". " + String.join(" ", problemTexts)));
    }

    public PasswordStrength strength() {
        return strength;
    }

    public List<String> problems() {
        return problemTexts;
    }

    /** Segments filled for a reading: none before typing, one for "Too short" up to four for "Strong". */
    static int filledSegments(PasswordStrength strength) {
        return strength == null ? 0 : strength.ordinal() + 1;
    }

    /** Wipes a temporary copy. */
    static void wipe(char[] chars) {
        if (chars != null) {
            Arrays.fill(chars, '\0');
        }
    }
}
