package com.terrascope.ui.auth;

import com.terrascope.core.AppContext;
import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;

import java.time.Duration;

/** Snapshot shots of the sign-in screen and the first-run notice (DESIGN §F1, §J). */
public final class ScreenShots {

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("signin-first-run", 1440, 900, new SignInShot(true) {
            @Override
            public void prepare(ShotContext c) {
                c.waitUntil(() -> view.mode() == SignInView.Mode.CREATE, Duration.ofSeconds(10));
            }
        });
        Shots.register("signin-create-typing", 1440, 900, new SignInShot(false) {
            @Override
            public void prepare(ShotContext c) {
                c.fx(() -> {
                    view.setMode(SignInView.Mode.CREATE);
                    view.usernameControl().setText("sam");
                    view.displayNameControl().setText("Sam Okafor");
                    view.passwordInput().control().setText("harbour7");
                    view.confirmInput().control().setText("harbour7");
                    return null;
                });
                c.settle();
            }
        });
        Shots.register("signin-create-errors", 1440, 900, new SignInShot(false) {
            @Override
            public void prepare(ShotContext c) {
                c.fx(() -> {
                    view.setMode(SignInView.Mode.CREATE);
                    view.usernameControl().setText("alex");
                    view.passwordInput().control().setText("granite-Harbour-41");
                    view.confirmInput().control().setText("granite-Harbour-14");
                    view.submit();
                    return null;
                });
                c.settle();
            }
        });
        Shots.register("signin-wrong-password", 1440, 900, new SignInShot(false) {
            @Override
            public void prepare(ShotContext c) {
                attempt(c, "not-the-password");
            }
        });
        Shots.register("signin-locked", 1440, 900, new SignInShot(false) {
            @Override
            public void prepare(ShotContext c) {
                for (int i = 0; i < 5; i++) {
                    attempt(c, "wrong-" + i);
                }
            }
        });
        Shots.register("signin-small", 1100, 700, new SignInShot(false) {
            @Override
            public void prepare(ShotContext c) {
                c.fx(() -> {
                    view.usernameControl().setText("alex");
                    view.passwordInput().control().setText("terrascope-demo");
                    return null;
                });
                c.settle();
            }
        });
        Shots.register("notice-before-you-scan", 1440, 900, c -> {
            c.samples(false);
            AppContext app = c.app();
            app.accounts().register("sam", "Sam Okafor", "granite-Harbour-41".toCharArray());
            app.accounts().signIn("sam", "granite-Harbour-41".toCharArray());
            MainShell shell = c.shell(ViewIds.DASHBOARD);
            return shell.node();
        });
    }

    /** A sign-in screen in a window-less root, like the app shows it. */
    private abstract static class SignInShot implements Shot {
        private final boolean fresh;
        SignInView view;

        SignInShot(boolean fresh) {
            this.fresh = fresh;
        }

        @Override
        public Node build(ShotContext c) {
            c.samples(false);
            AppContext app = fresh ? FreshInstall.of(c.app()) : c.app();
            view = new SignInView(app);
            SignInView shown = view;
            c.onClose(shown::dispose);
            StackPane root = new StackPane(view.node());
            root.getStyleClass().add("ts-startup");
            view.onShown();
            return root;
        }

        void attempt(ShotContext c, String password) {
            c.fx(() -> {
                view.usernameControl().setText("alex");
                view.passwordInput().control().setText(password);
                view.submit();
                return null;
            });
            c.waitUntil(() -> !view.busy(), Duration.ofSeconds(10));
        }
    }
}
