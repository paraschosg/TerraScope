package com.terrascope.service;

/** Notified on a background thread when a {@link PacketView} changes. */
@FunctionalInterface
public interface PacketViewListener {

    /**
     * Rows were appended (at most about 20 times per second), or the filter finished catching up.
     *
     * @param rowCount the view's new size
     * @param complete true when every packet currently in the store has been tested
     */
    void onRows(int rowCount, boolean complete);
}
