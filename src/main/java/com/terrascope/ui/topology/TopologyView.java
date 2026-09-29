package com.terrascope.ui.topology;

import com.terrascope.ui.shell.StubContent;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

/** The map of known devices. */
public final class TopologyView implements View {

    private final Node node = StubContent.of("Topology");

    public TopologyView(UiContext ui) {
    }

    @Override
    public String id() {
        return ViewIds.TOPOLOGY;
    }

    @Override
    public String title() {
        return "Topology";
    }

    @Override
    public Node node() {
        return node;
    }
}
