package com.terrascope.fx3d.map;

/**
 * A connection between two nodes of the map.
 *
 * @param strong true = drawn thick and dark: a backbone link, or a link that carries traffic now
 */
public record MapLink(String fromId, String toId, boolean strong) {

    /** Radius of the prism of an ordinary link. */
    public static final double RADIUS = 0.7;
    /** Radius of the prism of a strong link. */
    public static final double STRONG_RADIUS = 1.5;

    /** True when the link joins these two nodes, in either direction. */
    public boolean joins(String oneId, String otherId) {
        return (fromId.equals(oneId) && toId.equals(otherId)) || (fromId.equals(otherId) && toId.equals(oneId));
    }
}
