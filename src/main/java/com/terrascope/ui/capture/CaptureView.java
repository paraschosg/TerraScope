package com.terrascope.ui.capture;

import com.terrascope.ui.shell.StubContent;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

/** Captures and inspects packets. */
public final class CaptureView implements View {

    private final Node node = StubContent.of("Capture");

    public CaptureView(UiContext ui) {
    }

    @Override
    public String id() {
        return ViewIds.CAPTURE;
    }

    @Override
    public String title() {
        return "Capture";
    }

    @Override
    public Node node() {
        return node;
    }
}
