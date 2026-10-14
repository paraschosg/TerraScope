package com.terrascope.demo;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.service.AccountException;
import com.terrascope.service.CaptureService;
import com.terrascope.service.HistoryService;
import com.terrascope.service.InsightsService;
import com.terrascope.service.InventoryService;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.service.ScanService;
import com.terrascope.service.SettingsService;
import com.terrascope.service.TerminalService;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Every service interface implemented in memory around one believable home-office network
 * (192.168.1.0/24, 31 devices, 16 scans and 9 captures over the last weeks, a dozen Wi-Fi
 * networks nearby), for
 * {@code -Dterrascope.demo=true}, screen development and screenshots.
 *
 * <p>The sample world is built relative to {@link SampleTime#now()} when the services are created,
 * so relative times ("3 hours ago") are always the same and, with a fixed start, so are all
 * dates. Scans and captures are simulated as sample time passes; with a
 * {@link SampleTime#manual manual} time nothing moves until {@link SampleTime#advance} is called.
 * The sample user is {@value #SAMPLE_USERNAME} ({@value #SAMPLE_DISPLAY_NAME}) with the password
 * {@value #SAMPLE_PASSWORD}; it has acknowledged the authorised-use notice.
 *
 * <p>Thread-safe. Close it (or the context it built) to stop every simulation.
 */
public final class SampleServices implements AutoCloseable {

    public static final String SAMPLE_USERNAME = "alex";
    public static final String SAMPLE_DISPLAY_NAME = "Alex Morgan";
    /** Test value for the sample account only. */
    public static final String SAMPLE_PASSWORD = "terrascope-demo";

    private final SampleTime time;
    private final EventBus events;
    private final SampleAccounts accounts;
    private final SettingsService settings;
    private final SampleRecorder recorder;
    private final SampleNetworkInfo network;
    private final SampleScanService scans;
    private final SampleCaptureService captures;
    private final SampleHistory history;
    private final SampleInventory inventory;
    private final SampleInsights insights;
    private final SampleTerminalService terminals;
    private final SampleWireless wireless;
    private final SampleWebReviewService webReviews;
    private final SampleSystemInfo systemInfo;
    private final SampleProcesses processes;
    private final SampleIds ids;

    private SampleServices(SampleTime time, EventBus events) {
        this.time = Objects.requireNonNull(time);
        this.events = Objects.requireNonNull(events);
        SampleWorld.Built world = SampleWorld.build(time.now());
        this.accounts = new SampleAccounts(events, time);
        accounts.seed(SAMPLE_USERNAME, SAMPLE_DISPLAY_NAME, SAMPLE_PASSWORD.toCharArray(), world.createdAt(),
                world.lastSignIn(), true, world.records());
        this.settings = accounts.settingsService();
        this.recorder = new SampleRecorder(events, accounts, time);
        this.network = new SampleNetworkInfo(world.devices());
        this.scans = new SampleScanService(events, accounts, time, world.devices());
        this.captures = new SampleCaptureService(events, accounts, time);
        this.history = new SampleHistory(accounts, events);
        this.inventory = new SampleInventory(accounts, events, time);
        this.insights = new SampleInsights(accounts, time, ZoneId.systemDefault());
        this.terminals = new SampleTerminalService(events, settings, time,
                new TerminalScript(world.devices(), network.neighbors()));
        this.wireless = new SampleWireless(events, time);
        this.webReviews = new SampleWebReviewService(events, time);
        this.systemInfo = new SampleSystemInfo(time);
        this.processes = new SampleProcesses(time);
        this.ids = new SampleIds(time);
    }

    /** Builds the sample services on {@code events}; nobody is signed in. */
    public static SampleServices create(SampleTime time, EventBus events) {
        return new SampleServices(time, events);
    }

    /**
     * A complete demo context on a new bus. The context closes these services when it closes.
     *
     * @param signedIn true = the sample user is signed in and the bus has delivered SignedIn
     */
    public static AppContext context(SampleTime time, boolean signedIn) {
        EventBus events = new EventBus();
        SampleServices services = create(time, events);
        if (signedIn) {
            services.signInSampleUser();
        }
        return services.context(AppPaths.fromSystem());
    }

    /** An {@link AppContext} over these services, marked as demo; closing it closes them. */
    public AppContext context(AppPaths paths) {
        return AppContext.builder(paths, events)
                .demo(true)
                .accounts(accounts)
                .settings(settings)
                .scans(scans)
                .network(network)
                .captures(captures)
                .history(history)
                .inventory(inventory)
                .insights(insights)
                .terminals(terminals)
                .wireless(wireless)
                .webReviews(webReviews)
                .systemInfo(systemInfo)
                .processes(processes)
                .ids(ids)
                .closeOnExit(this)
                .build();
    }

    /**
     * Signs in the sample user, acknowledges the authorised-use notice and waits until the bus
     * has delivered the resulting events. Call off the JavaFX thread.
     */
    public void signInSampleUser() {
        try {
            accounts.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD.toCharArray());
            if (!accounts.current().orElseThrow().user().authorizedUseAcknowledged()) {
                accounts.acknowledgeAuthorizedUse();
            }
        } catch (AccountException e) {
            throw new IllegalStateException("The sample user cannot sign in: " + e.getMessage(), e);
        }
        events.drain(Duration.ofSeconds(2));
    }

    public SampleTime time() {
        return time;
    }

    public EventBus events() {
        return events;
    }

    public com.terrascope.service.AccountService accounts() {
        return accounts;
    }

    public SettingsService settings() {
        return settings;
    }

    public NetworkInfoService network() {
        return network;
    }

    public ScanService scans() {
        return scans;
    }

    public CaptureService captures() {
        return captures;
    }

    public HistoryService history() {
        return history;
    }

    public InventoryService inventory() {
        return inventory;
    }

    public InsightsService insights() {
        return insights;
    }

    public TerminalService terminals() {
        return terminals;
    }

    public SampleWireless wireless() {
        return wireless;
    }

    /** Stops every simulation and releases the sample terminals. Idempotent. */
    @Override
    public void close() {
        ids.close();
        terminals.close();
        captures.close();
        scans.close();
        recorder.close();
    }
}
