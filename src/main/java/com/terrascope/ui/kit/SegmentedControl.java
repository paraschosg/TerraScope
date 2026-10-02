package com.terrascope.ui.kit;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * A segmented control ({@code ts-segmented}, DESIGN §E): an {@code HBox} of {@code ToggleButton}s in
 * one {@code ToggleGroup}. Exactly one segment is always selected; clicking the selected one keeps
 * it. Arrow keys move focus, Space selects. Use on the JavaFX thread.
 *
 * <pre>
 *   var period = new SegmentedControl&lt;&gt;(List.of(Period.values()), Period::label, Period.DAYS_30);
 *   period.valueProperty().addListener((o, a, b) -&gt; reload(b));
 * </pre>
 *
 * @param <T> the value of a segment
 */
public final class SegmentedControl<T> extends HBox {

    private final ToggleGroup group = new ToggleGroup();
    private final ObjectProperty<T> value = new SimpleObjectProperty<>(this, "value");
    private final List<T> items;
    private final List<ToggleButton> buttons = new ArrayList<>();

    public SegmentedControl(List<T> items, Function<? super T, String> label, T selected) {
        if (items.isEmpty()) {
            throw new IllegalArgumentException("A segmented control needs at least one item");
        }
        this.items = List.copyOf(items);
        getStyleClass().add("ts-segmented");
        setAccessibleRole(AccessibleRole.TOGGLE_BUTTON);
        for (T item : this.items) {
            ToggleButton button = new ToggleButton(label.apply(item));
            button.setMnemonicParsing(false);
            button.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            button.setToggleGroup(group);
            button.setUserData(item);
            button.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
                if (button.isSelected()) {
                    event.consume();
                }
            });
            buttons.add(button);
        }
        getChildren().setAll(buttons);
        group.selectedToggleProperty().addListener((obs, was, now) -> {
            if (now == null) {
                if (was != null) {
                    group.selectToggle(was);
                }
                return;
            }
            @SuppressWarnings("unchecked")
            T item = (T) now.getUserData();
            if (!Objects.equals(value.get(), item)) {
                value.set(item);
            }
        });
        value.addListener((obs, was, now) -> select(now));
        value.set(selected != null && this.items.contains(selected) ? selected : this.items.getFirst());
        select(value.get());
    }

    public ObjectProperty<T> valueProperty() {
        return value;
    }

    public T getValue() {
        return value.get();
    }

    /** Values not among the items are ignored. */
    public void setValue(T item) {
        if (items.contains(item)) {
            value.set(item);
        }
    }

    /** Disables one segment (the selected segment cannot be disabled). */
    public void setDisabled(T item, boolean disabled) {
        int index = items.indexOf(item);
        if (index >= 0 && !(disabled && Objects.equals(item, value.get()))) {
            buttons.get(index).setDisable(disabled);
        }
    }

    /** The segments, e.g. to give one an accessible help text. */
    public List<ToggleButton> segments() {
        return List.copyOf(buttons);
    }

    private void select(T item) {
        int index = items.indexOf(item);
        if (index < 0) {
            return;
        }
        Toggle toggle = buttons.get(index);
        if (group.getSelectedToggle() != toggle) {
            group.selectToggle(toggle);
        }
    }
}
