package com.terrascope.ui.web;

import com.terrascope.dev.FxToolkit;
import com.terrascope.ui.history.ScreenFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class WebCheckViewTest {

    @TempDir
    Path home;

    private ScreenFixture f;
    private WebCheckView view;

    @BeforeEach
    void setUp() {
        f = new ScreenFixture(home);
        view = FxToolkit.call(() -> {
            WebCheckView v = new WebCheckView(f.ui);
            v.onShown();
            return v;
        });
        f.await(view::loaded);
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(() -> {
            view.onHidden();
            view.dispose();
        });
        f.close();
    }

    @Test
    void loadsTheDemoSessionWithFindingsAndTree() {
        assertTrue(view.loaded());
        // the demo seeds exchanges, findings and a tree; the view renders them without throwing
        assertTrue(FxToolkit.call(() -> view.node() != null));
    }

    @Test
    void selectingAPageDoesNotThrow() {
        FxToolkit.run(() -> view.selectUrlEndingWith("/login"));
        assertTrue(FxToolkit.call(() -> view.node() != null));
    }

    @Test
    void startingAndStoppingTheProxyUpdatesStatus() {
        FxToolkit.run(() -> view.startProxyForShot("http://demo-shop.test"));
        assertTrue(f.app.webReviews().proxyStatus().running(), "proxy reports running");
        FxToolkit.run(() -> f.app.webReviews().stopProxy());
        assertTrue(FxToolkit.call(() -> !f.app.webReviews().proxyStatus().running()));
    }
}
