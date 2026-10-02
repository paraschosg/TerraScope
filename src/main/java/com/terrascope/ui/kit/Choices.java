package com.terrascope.ui.kit;

import javafx.scene.control.ComboBox;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.ListCell;
import javafx.util.StringConverter;

import java.util.Collection;
import java.util.function.Function;

/**
 * Combo boxes as DESIGN §E wants them: the box like a text field, popup cells 32 px with the
 * selected item in Semibold on accent-subtle and a trailing check. Use on the JavaFX thread.
 */
public final class Choices {

    private Choices() {
    }

    public static <T> ComboBox<T> combo(Collection<T> items, Function<? super T, String> label, T selected) {
        ComboBox<T> combo = new ComboBox<>();
        combo.getItems().setAll(items);
        style(combo, label);
        if (selected != null) {
            combo.setValue(selected);
        }
        return combo;
    }

    /** Applies the labels and the trailing-check popup cells to an existing combo box. */
    public static <T> void style(ComboBox<T> combo, Function<? super T, String> label) {
        combo.setConverter(new StringConverter<>() {
            @Override
            public String toString(T item) {
                return item == null ? "" : label.apply(item);
            }

            @Override
            public T fromString(String text) {
                return null;
            }
        });
        combo.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                setText(label.apply(item));
                boolean chosen = item.equals(combo.getValue());
                setGraphic(chosen ? Icons.of(Icon.CHECK) : null);
                setContentDisplay(ContentDisplay.RIGHT);
                setGraphicTextGap(12);
            }
        });
        combo.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : label.apply(item));
                setGraphic(null);
            }
        });
        combo.setVisibleRowCount(8);
    }
}
