package com.terrascope;

import com.terrascope.capture.CaptureModule;
import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.data.DataModule;
import com.terrascope.ids.IdsModule;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.processes.ProcessModule;
import com.terrascope.scan.ScanModule;
import com.terrascope.system.SystemModule;
import com.terrascope.terminal.TerminalModule;
import com.terrascope.web.WebModule;
import com.terrascope.wifi.WifiModule;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the {@link AppContext}: from the module factories for the real app, or from the
 * sample services of package {@code demo}. Call off the JavaFX thread; building may take a moment.
 */
public final class Wiring {

    private Wiring() {
    }

    /** Sample services on the wall clock, nobody signed in. */
    public static AppContext demo() {
        return SampleServices.context(SampleTime.system(), false);
    }

    /**
     * Sample services with the sample user "alex" signed in and the authorised-use notice
     * acknowledged. The clock starts at {@link SampleTime#REFERENCE} and then runs, so dates in
     * screenshots are reproducible and simulations still move.
     */
    public static AppContext demoSignedIn() {
        return SampleServices.context(SampleTime.startingAt(SampleTime.REFERENCE), true);
    }

    /**
     * The real services. The data module is registered first so that it closes last: it must
     * outlive the engines, whose final events it stores.
     *
     * @throws RuntimeException when a module cannot be created (for example because it is not
     *                          built yet); whatever was created is closed again first
     */
    public static AppContext production() {
        AppPaths paths = AppPaths.fromSystem();
        EventBus events = new EventBus();
        List<AutoCloseable> created = new ArrayList<>();
        try {
            DataModule data = DataModule.create(paths, events);
            created.add(data);
            ScanModule scan = ScanModule.create(events, data.accounts(), data.settings());
            created.add(scan);
            CaptureModule capture = CaptureModule.create(paths, events, data.accounts(), data.settings());
            created.add(capture);
            TerminalModule terminal = TerminalModule.create(events, data.settings());
            created.add(terminal);
            WifiModule wifi = WifiModule.create(events, scan.network());
            created.add(wifi);
            WebModule web = WebModule.create(paths, events, data.accounts());
            created.add(web);
            SystemModule system = SystemModule.create(paths);
            created.add(system);
            ProcessModule processes = ProcessModule.create();
            created.add(processes);
            IdsModule ids = IdsModule.create(paths, capture.captures(), scan.network());
            created.add(ids);
            return AppContext.builder(paths, events)
                    .demo(false)
                    .accounts(data.accounts())
                    .settings(data.settings())
                    .history(data.history())
                    .inventory(data.inventory())
                    .insights(data.insights())
                    .scans(scan.scans())
                    .network(scan.network())
                    .captures(capture.captures())
                    .terminals(terminal.terminals())
                    .wireless(wifi.wireless())
                    .webReviews(web.webReviews())
                    .systemInfo(system.systemInfo())
                    .processes(processes.processes())
                    .ids(ids.ids())
                    .closeOnExit(data)
                    .closeOnExit(scan)
                    .closeOnExit(capture)
                    .closeOnExit(terminal)
                    .closeOnExit(wifi)
                    .closeOnExit(web)
                    .closeOnExit(system)
                    .closeOnExit(processes)
                    .closeOnExit(ids)
                    .build();
        } catch (RuntimeException | Error e) {
            for (int i = created.size() - 1; i >= 0; i--) {
                try {
                    created.get(i).close();
                } catch (Exception closing) {
                    e.addSuppressed(closing);
                }
            }
            events.close();
            throw e;
        }
    }

    /** {@link #demo()} when {@code -Dterrascope.demo=true}, else {@link #production()}. */
    public static AppContext fromSystem() {
        return Boolean.getBoolean("terrascope.demo") ? demo() : production();
    }
}
