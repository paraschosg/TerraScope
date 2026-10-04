package com.terrascope.fx3d.kit;

import javafx.scene.paint.Color;

/**
 * The few strokes the 2D views are made of. The views draw through this interface, so what they
 * draw can be checked without a screen.
 *
 * <p>Coordinates are logical pixels, x to the right and y down. Angles are degrees in the sense
 * of the screen: 0 points right, 90 points down.
 */
public interface Painter {

    void disc(double x, double y, double radius, Color fill);

    /** A circle line whose middle runs at {@code radius}. */
    void ring(double x, double y, double radius, double width, Color stroke);

    /** Part of a circle line, from {@code fromDegrees} over {@code sweepDegrees}. */
    void arc(double x, double y, double radius, double fromDegrees, double sweepDegrees, double width, Color stroke);

    /** A filled slice of a disc. */
    void wedge(double x, double y, double radius, double fromDegrees, double sweepDegrees, Color fill);

    /** An upright square around a centre. */
    void square(double x, double y, double half, Color fill);

    /** An upright triangle around a centre, {@code half} from the centre to each side's end. */
    default void triangle(double x, double y, double half, Color fill) {
        disc(x, y, half, fill);
    }

    void line(double x0, double y0, double x1, double y1, double width, Color stroke);

    /** The rounded box of a label with its text. */
    void label(PlacedLabel label);
}
