package com.terrascope.ui.kit;

import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * One place that is either showing its content, loading, empty, or failed: the four states every
 * card and screen region needs. {@link #load} runs the work off the JavaFX thread and moves
 * through loading to content or error by itself, with "Try again" calling it again.
 *
 * <pre>
 *   StatePane devices = new StatePane(table);
 *   devices.load(() -&gt; inventory.devices(), rows -&gt; {
 *       table.getItems().setAll(rows);
 *       if (rows.isEmpty()) devices.showEmpty(new EmptyState(Icon.CLOCK, "Nothing here yet", "..."));
 *   }, "Loading devices");
 * </pre>
 *
 * Call on the JavaFX thread. {@link #dispose} cancels a running load.
 */
public final class StatePane extends StackPane {

    public enum State { CONTENT, LOADING, EMPTY, ERROR }

    private final ReadOnlyObjectWrapper<State> state = new ReadOnlyObjectWrapper<>(this, "state", State.CONTENT);
    private Node content;
    private UiWork.Handle loading;

    public StatePane() {
        this(null);
    }

    public StatePane(Node content) {
        getStyleClass().add("ts-state-pane");
        setMinSize(0, 0);
        setAlignment(Pos.CENTER);
        setContent(content);
    }

    /** Sets the content node and shows it. */
    public void setContent(Node content) {
        this.content = content;
        showContent();
    }

    public Node getContent() {
        return content;
    }

    public void showContent() {
        swap(content, State.CONTENT);
    }

    public void showLoading(String words) {
        swap(new LoadingIndicator(words), State.LOADING);
    }

    public void showEmpty(EmptyState empty) {
        swap(empty, State.EMPTY);
    }

    public void showError(Problem problem, Runnable retry) {
        swap(EmptyState.error(problem, retry), State.ERROR);
    }

    public ReadOnlyObjectProperty<State> stateProperty() {
        return state.getReadOnlyProperty();
    }

    public State getState() {
        return state.get();
    }

    /**
     * Shows "loading", runs {@code work} on a background thread, then calls {@code render} on the
     * JavaFX thread and shows the content (unless {@code render} chose another state). On failure
     * shows the error state with "Try again". A load started while one runs replaces it.
     */
    public <T> UiWork.Handle load(UiWork.Work<T> work, Consumer<? super T> render, String loadingWords) {
        Objects.requireNonNull(render);
        cancel();
        showLoading(loadingWords);
        UiWork.Handle[] self = new UiWork.Handle[1];
        self[0] = UiWork.run(work, value -> {
            if (loading == self[0]) {
                loading = null;
            }
            showContent();
            render.accept(value);
        }, problem -> {
            if (loading == self[0]) {
                loading = null;
            }
            showError(problem, () -> load(work, render, loadingWords));
        });
        loading = self[0];
        return loading;
    }

    /** Cancels a running load; its callbacks will not run. */
    public void cancel() {
        if (loading != null) {
            loading.close();
            loading = null;
        }
    }

    public void dispose() {
        cancel();
    }

    private void swap(Node node, State next) {
        if (node == null) {
            getChildren().clear();
        } else if (getChildren().size() != 1 || getChildren().getFirst() != node) {
            getChildren().setAll(node);
        }
        state.set(next);
    }
}
