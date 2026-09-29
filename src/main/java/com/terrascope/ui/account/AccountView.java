package com.terrascope.ui.account;

import com.terrascope.ui.shell.StubContent;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

/** Profile, privacy, recorded data and settings. */
public final class AccountView implements View {

    private final Node node = StubContent.of("Account & Settings");

    public AccountView(UiContext ui) {
    }

    @Override
    public String id() {
        return ViewIds.ACCOUNT;
    }

    @Override
    public String title() {
        return "Account & Settings";
    }

    @Override
    public Node node() {
        return node;
    }
}
