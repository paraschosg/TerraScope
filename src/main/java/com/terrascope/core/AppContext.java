package com.terrascope.core;

import com.terrascope.model.account.Session;
import com.terrascope.service.AccountService;
import com.terrascope.service.CaptureService;
import com.terrascope.service.HistoryService;
import com.terrascope.service.IdsService;
import com.terrascope.service.InsightsService;
import com.terrascope.service.InventoryService;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.service.ProcessService;
import com.terrascope.service.ScanService;
import com.terrascope.service.SettingsService;
import com.terrascope.service.SystemInfoService;
import com.terrascope.service.TerminalService;
import com.terrascope.service.WebReviewService;
import com.terrascope.service.WirelessService;

import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The services of one running app. Built once at start-up by {@code com.terrascope.Wiring} and
 * handed to every screen. Holds no UI.
 */
public final class AppContext implements AutoCloseable {

    private final AppPaths paths;
    private final EventBus events;
    private final boolean demo;
    private final AccountService accounts;
    private final SettingsService settings;
    private final ScanService scans;
    private final NetworkInfoService network;
    private final CaptureService captures;
    private final HistoryService history;
    private final InventoryService inventory;
    private final InsightsService insights;
    private final TerminalService terminals;
    private final WirelessService wireless;
    private final WebReviewService webReviews;
    private final SystemInfoService systemInfo;
    private final ProcessService processes;
    private final IdsService ids;
    private final List<AutoCloseable> resources;

    private AppContext(Builder builder) {
        this.paths = Objects.requireNonNull(builder.paths, "paths");
        this.events = Objects.requireNonNull(builder.events, "events");
        this.demo = builder.demo;
        this.accounts = Objects.requireNonNull(builder.accounts, "accounts");
        this.settings = Objects.requireNonNull(builder.settings, "settings");
        this.scans = Objects.requireNonNull(builder.scans, "scans");
        this.network = Objects.requireNonNull(builder.network, "network");
        this.captures = Objects.requireNonNull(builder.captures, "captures");
        this.history = Objects.requireNonNull(builder.history, "history");
        this.inventory = Objects.requireNonNull(builder.inventory, "inventory");
        this.insights = Objects.requireNonNull(builder.insights, "insights");
        this.terminals = Objects.requireNonNull(builder.terminals, "terminals");
        this.wireless = builder.wireless == null ? WirelessService.absent() : builder.wireless;
        this.webReviews = builder.webReviews == null ? WebReviewService.absent() : builder.webReviews;
        this.systemInfo = builder.systemInfo == null ? SystemInfoService.absent() : builder.systemInfo;
        this.processes = builder.processes == null ? ProcessService.absent() : builder.processes;
        this.ids = builder.ids == null ? IdsService.absent() : builder.ids;
        this.resources = List.copyOf(builder.resources);
    }

    public static Builder builder(AppPaths paths, EventBus events) {
        return new Builder(paths, events);
    }

    public AppPaths paths() {
        return paths;
    }

    public EventBus events() {
        return events;
    }

    /** True when the app runs on sample data ({@code -Dterrascope.demo=true}). */
    public boolean demo() {
        return demo;
    }

    public AccountService accounts() {
        return accounts;
    }

    public SettingsService settings() {
        return settings;
    }

    public ScanService scans() {
        return scans;
    }

    public NetworkInfoService network() {
        return network;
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

    /** The passive Wi-Fi survey; never available when the context was built without one. */
    public WirelessService wireless() {
        return wireless;
    }

    /** The passive web review; never available when the context was built without one. */
    public WebReviewService webReviews() {
        return webReviews;
    }

    /** Facts about this computer; every report fails when the context was built without it. */
    public SystemInfoService systemInfo() {
        return systemInfo;
    }

    /** Processes and performance; never available when the context was built without it. */
    public ProcessService processes() {
        return processes;
    }

    /** The home intrusion detection system; never available when the context was built without it. */
    public IdsService ids() {
        return ids;
    }

    /** The signed-in session, if any. */
    public Optional<Session> session() {
        return accounts.current();
    }

    /** Releases everything registered with {@link Builder#closeOnExit}, newest first, then the bus. */
    @Override
    public void close() {
        for (int i = resources.size() - 1; i >= 0; i--) {
            try {
                resources.get(i).close();
            } catch (Exception e) {
                System.getLogger(AppContext.class.getName()).log(Level.WARNING, "Close failed", e);
            }
        }
        events.close();
    }

    public static final class Builder {
        private final AppPaths paths;
        private final EventBus events;
        private boolean demo;
        private AccountService accounts;
        private SettingsService settings;
        private ScanService scans;
        private NetworkInfoService network;
        private CaptureService captures;
        private HistoryService history;
        private InventoryService inventory;
        private InsightsService insights;
        private TerminalService terminals;
        private WirelessService wireless;
        private WebReviewService webReviews;
        private SystemInfoService systemInfo;
        private ProcessService processes;
        private IdsService ids;
        private final List<AutoCloseable> resources = new ArrayList<>();

        private Builder(AppPaths paths, EventBus events) {
            this.paths = paths;
            this.events = events;
        }

        public Builder demo(boolean value) {
            this.demo = value;
            return this;
        }

        public Builder accounts(AccountService value) {
            this.accounts = value;
            return this;
        }

        public Builder settings(SettingsService value) {
            this.settings = value;
            return this;
        }

        public Builder scans(ScanService value) {
            this.scans = value;
            return this;
        }

        public Builder network(NetworkInfoService value) {
            this.network = value;
            return this;
        }

        public Builder captures(CaptureService value) {
            this.captures = value;
            return this;
        }

        public Builder history(HistoryService value) {
            this.history = value;
            return this;
        }

        public Builder inventory(InventoryService value) {
            this.inventory = value;
            return this;
        }

        public Builder insights(InsightsService value) {
            this.insights = value;
            return this;
        }

        public Builder terminals(TerminalService value) {
            this.terminals = value;
            return this;
        }

        /** Optional: without it {@link AppContext#wireless()} is never available. */
        public Builder wireless(WirelessService value) {
            this.wireless = value;
            return this;
        }

        /** Optional: without it {@link AppContext#webReviews()} is never available. */
        public Builder webReviews(WebReviewService value) {
            this.webReviews = value;
            return this;
        }

        /** Optional: without it {@link AppContext#systemInfo()} reports nothing. */
        public Builder systemInfo(SystemInfoService value) {
            this.systemInfo = value;
            return this;
        }

        /** Optional: without it {@link AppContext#processes()} is never available. */
        public Builder processes(ProcessService value) {
            this.processes = value;
            return this;
        }

        /** Optional: without it {@link AppContext#ids()} is never available. */
        public Builder ids(IdsService value) {
            this.ids = value;
            return this;
        }

        /** Registers something to close when the app exits (database, recorder, engines). */
        public Builder closeOnExit(AutoCloseable resource) {
            this.resources.add(Objects.requireNonNull(resource));
            return this;
        }

        public AppContext build() {
            return new AppContext(this);
        }
    }
}
