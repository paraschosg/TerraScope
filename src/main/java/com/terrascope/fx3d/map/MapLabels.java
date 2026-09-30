package com.terrascope.fx3d.map;

import com.terrascope.fx3d.kit.LabelRequest;
import com.terrascope.fx3d.kit.LabelStyle;
import com.terrascope.model.topology.NodeRole;

import java.util.ArrayList;
import java.util.List;

/** Says which nodes of a map ask for a label, and what the label says. */
public final class MapLabels {

    /** Which nodes carry a label. */
    public enum Reach {
        /** The gateway only: the dashboard card. */
        GATEWAY_ONLY,
        /** Gateway, this computer, hubs, noted nodes, the selection and the hovered node. */
        KEY,
        /** Every node; the planner keeps the most important ones. */
        ALL
    }

    /** What the label of this computer says. */
    public static final String YOU = "You";
    /** Added to the label of a host this account has not seen before. */
    public static final String NEW_MARK = "NEW";

    private static final String SEPARATOR = " · ";

    private MapLabels() {
    }

    public static List<LabelRequest> requests(MapPicture picture, Reach reach, String selectedId, String hoveredId) {
        List<LabelRequest> requests = new ArrayList<>();
        for (MapNode node : picture.nodes()) {
            boolean hovered = node.id().equals(hoveredId);
            boolean selected = node.id().equals(selectedId);
            boolean wanted = switch (reach) {
                case GATEWAY_ONLY -> node.role() == NodeRole.GATEWAY;
                case KEY -> node.key() || node.noted() || hovered || selected;
                case ALL -> true;
            };
            if (!wanted) {
                continue;
            }
            boolean pinned = reach != Reach.GATEWAY_ONLY && (hovered || selected);
            requests.add(new LabelRequest(
                    node.id(),
                    text(node, pinned || node.noted()),
                    style(node, pinned),
                    priority(node, hovered && pinned, selected && pinned),
                    pinned,
                    node.x(), -node.height(), node.z(),
                    node.drawnRadius()));
        }
        return requests;
    }

    /** The label of a node; with its detail when {@code full}. */
    public static String text(MapNode node, boolean full) {
        String name = node.role() == NodeRole.THIS_COMPUTER ? YOU : firstNonBlank(node.label(), node.id());
        StringBuilder text = new StringBuilder(name);
        if (full && !node.detail().isBlank() && !node.detail().equals(name)) {
            text.append(SEPARATOR).append(node.detail().strip());
        }
        if (node.fresh()) {
            text.append(' ').append(NEW_MARK);
        }
        return text.toString();
    }

    private static LabelStyle style(MapNode node, boolean pinned) {
        if (pinned) {
            return LabelStyle.ACCENT;
        }
        return node.role() == NodeRole.GATEWAY ? LabelStyle.GATEWAY : LabelStyle.PLAIN;
    }

    private static int priority(MapNode node, boolean hovered, boolean selected) {
        if (hovered) {
            return LabelRequest.HOVERED;
        }
        if (selected) {
            return LabelRequest.SELECTED;
        }
        return switch (node.role()) {
            case GATEWAY -> LabelRequest.GATEWAY;
            case THIS_COMPUTER -> LabelRequest.THIS_COMPUTER;
            case GROUP -> LabelRequest.HUB;
            case HOST -> LabelRequest.HOST;
        };
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? second : first.strip();
    }
}
