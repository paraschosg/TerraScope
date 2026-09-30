package com.terrascope.fx3d.hero;

import com.terrascope.fx3d.kit.SceneView;

/**
 * Draws the sign-in globe, in 3D or as a flat picture.
 *
 * <p>Framing (docs/DESIGN.md §F1): the sign-in card is {@value #CARD_WIDTH} wide and
 * {@value #CARD_MARGIN} from the right edge. In a view at least {@value #SIDE_BY_SIDE_WIDTH} wide
 * the globe sits in the middle of the space left of the card; in a narrower view it is centred.
 */
public interface GlobeView extends SceneView {

    double CARD_WIDTH = 360;
    double CARD_MARGIN = 96;
    double SIDE_BY_SIDE_WIDTH = 900;
    /** Camera pitch, degrees. */
    double PITCH = -14;
    /** The globe with its orbits spans this many globe radii from its centre to the edge of the frame. */
    double FRAMED_RADII = 2.0;

    /** @param time the time of the picture; the globe's spin and the satellites follow from it */
    void draw(double time);

    /** Horizontal pixel of the globe's centre in a view of this width. */
    static double centreX(double width) {
        if (width < SIDE_BY_SIDE_WIDTH) {
            return width / 2;
        }
        return (width - CARD_WIDTH - CARD_MARGIN) / 2;
    }

    /** Pixels per world unit at the globe's centre. */
    static double pixelsPerUnit(double width, double height) {
        double room = Math.min(width < SIDE_BY_SIDE_WIDTH ? width : width - CARD_WIDTH - CARD_MARGIN, height);
        return Math.max(1e-3, room / 2 / (FRAMED_RADII * GlobeModel.RADIUS));
    }
}
