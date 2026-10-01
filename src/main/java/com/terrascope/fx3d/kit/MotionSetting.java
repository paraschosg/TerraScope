package com.terrascope.fx3d.kit;

import javafx.beans.InvalidationListener;
import javafx.beans.WeakInvalidationListener;
import javafx.beans.value.ObservableValue;

/**
 * Whether a scene moves with reduced motion: when the app asks for it ({@code UserSettings.reducedMotion})
 * or when Windows does ("Animation effects" off).
 *
 * <p>The Windows setting is a property of the whole toolkit. A scene listens to it weakly, so a
 * scene that is dropped without {@link #close} can still be collected.
 */
public final class MotionSetting {

    private final ObservableValue<Boolean> system;
    private final Runnable onChange;
    private final InvalidationListener listener;
    private final WeakInvalidationListener weakListener;
    private boolean requested;
    private boolean reduced;
    private boolean closed;

    /**
     * @param system   the setting of the operating system, {@code Platform.getPreferences().reducedMotionProperty()}
     * @param onChange told after {@link #reduced()} changed
     */
    public MotionSetting(ObservableValue<Boolean> system, Runnable onChange) {
        this.system = system;
        this.onChange = onChange;
        this.listener = observable -> update();
        this.weakListener = new WeakInvalidationListener(listener);
        system.addListener(weakListener);
        reduced = systemWants();
    }

    /** The app's own wish. */
    public void request(boolean reducedMotion) {
        requested = reducedMotion;
        update();
    }

    /** True = no idle motion and no transitions. */
    public boolean reduced() {
        return reduced;
    }

    /** Stops listening to the operating system. */
    public void close() {
        if (!closed) {
            closed = true;
            system.removeListener(weakListener);
        }
    }

    private void update() {
        if (closed) {
            return;
        }
        boolean next = requested || systemWants();
        if (next != reduced) {
            reduced = next;
            onChange.run();
        }
    }

    private boolean systemWants() {
        return Boolean.TRUE.equals(system.getValue());
    }
}
