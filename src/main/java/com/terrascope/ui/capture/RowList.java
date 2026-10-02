package com.terrascope.ui.capture;

import javafx.collections.ObservableListBase;

import java.util.Objects;

/**
 * The items of the packet table: the row numbers 0 to size - 1, and nothing else. It holds a
 * count, never one object per packet; the table asks the {@link SummaryCache} for what a row
 * shows. It only grows, like a {@code PacketView}. Use on the JavaFX thread.
 */
final class RowList extends ObservableListBase<Integer> {

    private int size;

    @Override
    public Integer get(int index) {
        Objects.checkIndex(index, size);
        return index;
    }

    @Override
    public int size() {
        return size;
    }

    /** Appends rows up to {@code newSize}; smaller sizes are ignored. */
    void grow(int newSize) {
        if (newSize <= size) {
            return;
        }
        int from = size;
        beginChange();
        size = newSize;
        nextAdd(from, newSize);
        endChange();
    }
}
