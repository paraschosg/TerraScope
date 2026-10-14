package com.terrascope.ui.history;

import com.terrascope.core.AppContext;
import com.terrascope.dev.ShotContext;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;

import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;
import com.terrascope.service.HistoryService;
import com.terrascope.service.InventoryService;


import java.lang.reflect.Proxy;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

/**
 * For the snapshot shots of this module: the shell over the sample services with one service
 * swapped (empty, failing or slow), so that empty, error and loading states can be pictured.
 * JavaFX thread.
 */
public final class ShotSupport {

    private static volatile MainShell last;

    private ShotSupport() {
    }

    /**
     * A shell over {@code c.app()} whose services pass through {@code change}; disposed when the
     * shot is done. The context it builds is not closed: it shares the sample services.
     */
    public static MainShell shell(ShotContext c, String viewId, UnaryOperator<AppContext.Builder> change) {
        AppContext app = c.app();
        AppContext.Builder builder = AppContext.builder(app.paths(), app.events())
                .demo(app.demo())
                .accounts(app.accounts())
                .settings(app.settings())
                .scans(app.scans())
                .network(app.network())
                .captures(app.captures())
                .history(app.history())
                .inventory(app.inventory())
                .insights(app.insights())
                .terminals(app.terminals())
                .wireless(app.wireless())
                .webReviews(app.webReviews())
                .systemInfo(app.systemInfo())
                .processes(app.processes())
                .ids(app.ids());
        MainShell shell = new MainShell(change.apply(builder).build(), c.clock(), Screen.ALL);
        last = shell;
        c.onClose(shell::dispose);
        shell.start(viewId);
        return shell;
    }

    /** An inventory that has never seen anything. */
    public static InventoryService emptyInventory() {
        return new InventoryService() {
            public List<Device> devices(String query) {
                return List.of();
            }

            public Optional<Device> device(long deviceId) {
                return Optional.empty();
            }

            public Optional<Device> deviceByAddress(String address) {
                return Optional.empty();
            }

            public Optional<Device> deviceOf(String address, String mac) {
                return Optional.empty();
            }

            public Device describe(long deviceId, String label, String notes) {
                throw new NoSuchElementException();
            }

            public Device markKnown(long deviceId) {
                throw new NoSuchElementException();
            }

            public List<DeviceSighting> sightings(long deviceId, int limit) {
                return List.of();
            }

            public void forget(long deviceId) {
            }

            public long countDevices() {
                return 0;
            }
        };
    }

    /** An inventory whose reads fail the way a broken database would. */
    public static InventoryService failingInventory() {
        InventoryService empty = emptyInventory();
        return (InventoryService) Proxy.newProxyInstance(ShotSupport.class.getClassLoader(),
                new Class<?>[] {InventoryService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("devices")) {
                        throw new IllegalStateException("database is locked (sample failure)");
                    }
                    return method.invoke(empty, args);
                });
    }

    /** Every call of {@code type} waits until the shot is done: the loading state. */
    public static <T> T slow(ShotContext c, Class<T> type, T base) {
        CountDownLatch done = new CountDownLatch(1);
        c.onClose(done::countDown);
        Object proxy = Proxy.newProxyInstance(ShotSupport.class.getClassLoader(), new Class<?>[] {type},
                (self, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return method.invoke(base, args);
                    }
                    done.await(20, TimeUnit.SECONDS);
                    return method.invoke(base, args);
                });
        return type.cast(proxy);
    }

    /** History records that fail to load. */
    public static HistoryService failingHistory(HistoryService base) {
        return (HistoryService) Proxy.newProxyInstance(ShotSupport.class.getClassLoader(),
                new Class<?>[] {HistoryService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("scans") || method.getName().equals("captures")) {
                        throw new IllegalStateException("database is locked (sample failure)");
                    }
                    return method.invoke(base, args);
                });
    }

    /** History with nothing recorded. */
    public static HistoryService emptyHistory(HistoryService base) {
        return (HistoryService) Proxy.newProxyInstance(ShotSupport.class.getClassLoader(),
                new Class<?>[] {HistoryService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("scans") || method.getName().equals("captures")) {
                        return List.of();
                    }
                    if (method.getReturnType() == Optional.class) {
                        return Optional.empty();
                    }
                    return method.invoke(base, args);
                });
    }

    /** The ordinary shell, reading "now" from sample time. */
    public static MainShell shell(ShotContext c, String viewId) {
        last = c.shell(viewId);
        return last;
    }

    /** The shell the latest shot of this module built. */
    public static MainShell last() {
        return last;
    }
}
