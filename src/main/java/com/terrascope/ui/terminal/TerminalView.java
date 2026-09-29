package com.terrascope.ui.terminal;

import com.terrascope.ui.shell.StubContent;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

/** Tabbed PowerShell terminals. */
public final class TerminalView implements View {

    private final Node node = StubContent.of("Terminal");

    public TerminalView(UiContext ui) {
    }

    @Override
    public String id() {
        return ViewIds.TERMINAL;
    }

    @Override
    public String title() {
        return "Terminal";
    }

    @Override
    public Node node() {
        return node;
    }
}
