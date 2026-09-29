package com.terrascope.ui.dashboard;

import com.terrascope.ui.shell.StubContent;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

/** What this account has learned. */
public final class DashboardView implements View {

    private final Node node = StubContent.of("Dashboard");

    public DashboardView(UiContext ui) {
    }

    @Override
    public String id() {
        return ViewIds.DASHBOARD;
    }

    @Override
    public String title() {
        return "Dashboard";
    }

    @Override
    public Node node() {
        return node;
    }
}
