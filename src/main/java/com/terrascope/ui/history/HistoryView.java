package com.terrascope.ui.history;

import com.terrascope.ui.shell.StubContent;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

/** Past scans, captures and the device inventory. */
public final class HistoryView implements View {

    private final Node node = StubContent.of("History & Devices");

    public HistoryView(UiContext ui) {
    }

    @Override
    public String id() {
        return ViewIds.HISTORY;
    }

    @Override
    public String title() {
        return "History & Devices";
    }

    @Override
    public Node node() {
        return node;
    }
}
