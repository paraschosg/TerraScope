package com.terrascope.ui.account;

import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Motion;
import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.util.Duration;

/**
 * The inline "Saved" of DESIGN §F8: a check and the word, shown for two seconds after a setting
 * was stored (fading in and out in the small tier). Use on the JavaFX thread.
 */
final class SavedNote extends Label {

    static final Duration SHOWN_FOR = Duration.seconds(2);

    private final PauseTransition hold = new PauseTransition(SHOWN_FOR);
    private Animation fading;

    SavedNote() {
        super("Saved", Icons.of(Icon.CHECK));
        getStyleClass().add("ts-saved-note");
        setMinWidth(Region.USE_PREF_SIZE);
        setOpacity(0);
        setVisible(false);
        hold.setOnFinished(e -> hide());
    }

    /** Shows the note (again) for two seconds. */
    void flash() {
        stopAll();
        setVisible(true);
        setAccessibleText("Saved");
        fading = Motion.fadeIn(this, Motion.Tier.SMALL);
        hold.playFromStart();
    }

    boolean showing() {
        return isVisible();
    }

    /** Hides it at once (screen hidden, disposed). */
    void reset() {
        stopAll();
        setOpacity(0);
        setVisible(false);
    }

    private void hide() {
        fading = Motion.fadeOut(this, Motion.Tier.SMALL, () -> setVisible(false));
    }

    private void stopAll() {
        hold.stop();
        if (fading != null) {
            fading.stop();
            fading = null;
        }
    }
}
