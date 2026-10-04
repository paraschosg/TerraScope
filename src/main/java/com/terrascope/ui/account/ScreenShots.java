package com.terrascope.ui.account;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest.ShowSettings;
import com.terrascope.ui.shell.NavRequest.ShowSettings.Category;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.util.Locale;

/** Snapshot shots of Account &amp; Settings (DESIGN §F8, §J). */
public final class ScreenShots {

    private ScreenShots() {
    }

    public static void register() {
        for (Category category : Category.values()) {
            String name = "account-" + category.name().toLowerCase(Locale.ROOT).replace('_', '-');
            Shots.register(name, 1440, 900, new AccountShot(category, null));
        }
        Shots.register("account-small", 1100, 700, new AccountShot(Category.PRIVACY, null));
        Shots.register("account-saved", 1440, 900, new AccountShot(Category.CAPTURE, (c, v) -> {
            c.fx(() -> {
                v.packetLimitControl().setText("250000");
                v.packetLimitControl().fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            c.waitUntil(() -> v.savedNote(Category.CAPTURE).showing(), Duration.ofSeconds(10));
            c.pause(Duration.ofMillis(400));
        }));
        Shots.register("account-capture-invalid", 1440, 900, new AccountShot(Category.CAPTURE, (c, v) -> c.fx(() -> {
            v.packetLimitControl().setText("12");
            v.packetLimitControl().fireEvent(new javafx.event.ActionEvent());
            return null;
        })));
        Shots.register("account-password-typing", 1440, 900, new AccountShot(Category.PASSWORD, (c, v) -> c.fx(() -> {
            v.currentPasswordInput().control().setText("terrascope-demo");
            v.newPasswordInput().control().setText("granite-Harbour-41");
            v.confirmPasswordInput().control().setText("granite-Harbour-41");
            return null;
        })));
        Shots.register("account-password-wrong", 1440, 900, new AccountShot(Category.PASSWORD, (c, v) -> {
            c.fx(() -> {
                v.currentPasswordInput().control().setText("not-my-password");
                v.newPasswordInput().control().setText("granite-Harbour-41");
                v.confirmPasswordInput().control().setText("granite-Harbour-41");
                v.submitPasswordChange();
                return null;
            });
            c.waitUntil(() -> v.currentPasswordInput().field().invalid(), Duration.ofSeconds(10));
        }));
        Shots.register("account-record-commands", 1440, 900, new AccountShot(Category.PRIVACY, (c, v) -> c.fx(() -> {
            v.switchOf(AccountView.Recording.TERMINAL_COMMANDS).setSelected(true);
            return null;
        })));
        Shots.register("account-delete-data", 1440, 900, new AccountShot(Category.YOUR_DATA, (c, v) -> {
            c.fx(() -> {
                v.deleteDataButton().fire();
                return null;
            });
            c.waitUntil(() -> v.deleteDialog() != null, Duration.ofSeconds(10));
            c.fx(() -> {
                v.deleteDialog().wordControl().setText("DELETE");
                v.deleteDialog().passwordInput().control().setText("terrascope-demo");
                return null;
            });
        }));
        Shots.register("account-delete-account", 1440, 900, new AccountShot(Category.YOUR_DATA, (c, v) -> {
            c.fx(() -> {
                v.deleteAccountButton().fire();
                return null;
            });
            c.waitUntil(() -> v.deleteDialog() != null, Duration.ofSeconds(10));
        }));
    }

    private static AccountView view(MainShell shell) {
        return (AccountView) shell.view(ViewIds.ACCOUNT).orElseThrow();
    }

    private interface Step {
        void run(ShotContext c, AccountView view) throws Exception;
    }

    /** Account &amp; Settings of the sample user on one category, then an optional step. */
    private static final class AccountShot implements Shot {
        private final Category category;
        private final Step step;
        private MainShell shell;

        AccountShot(Category category, Step step) {
            this.category = category;
            this.step = step;
        }

        @Override
        public Node build(ShotContext c) {
            shell = c.shell(ViewIds.ACCOUNT);
            shell.show(ViewIds.ACCOUNT, new ShowSettings(category));
            return shell.node();
        }

        @Override
        public void prepare(ShotContext c) throws Exception {
            AccountView view = c.fx(() -> view(shell));
            if (category == Category.YOUR_DATA) {
                c.waitUntil(() -> view.counts() != null, Duration.ofSeconds(10));
            }
            if (step != null) {
                step.run(c, view);
            }
            c.settle();
        }
    }
}
