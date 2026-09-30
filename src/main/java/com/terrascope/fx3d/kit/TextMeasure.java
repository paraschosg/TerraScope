package com.terrascope.fx3d.kit;

/** Measures one line of label text in the label font, in logical pixels. */
public interface TextMeasure {

    double width(String text);

    /** Height of a line, from the top of the tallest letter to the bottom of the deepest. */
    double lineHeight();

    /** Distance from the top of a line to its baseline. */
    double ascent();
}
