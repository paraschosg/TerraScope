package com.terrascope.fx3d.map;

/** What the user does on a map, as the view reports it. Called on the JavaFX thread. */
public interface MapPointer {

    /** The pointer rests on this node; null when it rests on none. */
    void hovered(String nodeId);

    /**
     * A click that was not a drag.
     *
     * @param nodeId the node under the pointer, or null for a click beside every node
     * @param clicks 1 for a click, 2 for the second click of a double-click
     */
    void clicked(String nodeId, int clicks);

    /** The pointer moved this many pixels with the button down. */
    void dragged(double right, double down);

    /**
     * @param notches steps of the mouse wheel; positive = towards the map
     * @return true when the map zoomed
     */
    boolean scrolled(double notches);

    /** The view has a new size. */
    void resized(double width, double height);
}
