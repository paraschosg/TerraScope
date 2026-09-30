package com.terrascope.fx3d.kit;

/**
 * A label with its place in the view, in whole logical pixels.
 *
 * @param x left edge of the label's box
 * @param y top edge of the label's box
 */
public record PlacedLabel(String key, String text, LabelStyle style, double x, double y, double width, double height) {

    /** Space between the text and the edge of the box, left and right. */
    public static final double PADDING_X = 5;
    /** Space between the text and the edge of the box, above and below. */
    public static final double PADDING_Y = 2;
    /** Corner radius of the box. */
    public static final double CORNER = 4;
}
