package com.terrascope.ui.scan;

import com.terrascope.ui.shell.StubContent;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

/** Finds devices, open ports and services. */
public final class ScannerView implements View {

    private final Node node = StubContent.of("Scanner");

    public ScannerView(UiContext ui) {
    }

    @Override
    public String id() {
        return ViewIds.SCANNER;
    }

    @Override
    public String title() {
        return "Scanner";
    }

    @Override
    public Node node() {
        return node;
    }
}
