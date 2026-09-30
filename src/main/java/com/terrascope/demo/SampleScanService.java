package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Subscription;
import com.terrascope.model.Availability;
import com.terrascope.model.account.Session;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.service.AccountService;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanException.Kind;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import com.terrascope.service.ScanService;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Scans the sample network. Validation and plans are real; the scan itself is a
 * {@link SampleScanJob} of 8 to 12 seconds of sample time. Targets outside the sample network
 * yield a finished scan with no hosts up. Both engines are available; nmap with OS detection
 * fails the way it does for a user without administrator rights. Thread-safe; one scan at a time;
 * the running scan is cancelled when the user signs out.
 */
final class SampleScanService implements ScanService, AutoCloseable {

    private final EventBus events;
    private final AccountService accounts;
    private final SampleTime time;
    private final List<SampleDevice> devices;
    private final Object lock = new Object();
    private final Subscription signOuts;
    private SampleScanJob running;

    SampleScanService(EventBus events, AccountService accounts, SampleTime time, List<SampleDevice> devices) {
        this.events = events;
        this.accounts = accounts;
        this.time = time;
        this.devices = List.copyOf(devices);
        this.signOuts = events.subscribe(SignedOut.class, ignored -> running().ifPresent(ScanJob::cancel));
    }

    @Override
    public Availability availability(ScanEngineKind engine) {
        return engine == ScanEngineKind.NMAP
                ? Availability.ready(SampleNetwork.NMAP_VERSION)
                : Availability.ready(SampleNetwork.BUILT_IN_VERSION);
    }

    @Override
    public List<ScanProfile> profiles() {
        return ScanProfile.builtIn();
    }

    @Override
    public ScanPlan plan(ScanRequest request) throws InvalidSpecException {
        return ScanPlanner.plan(Objects.requireNonNull(request)).plan();
    }

    @Override
    public ScanJob start(ScanRequest request, ScanListener listener) throws InvalidSpecException, ScanException {
        ScanPlanner.Planned planned = ScanPlanner.plan(Objects.requireNonNull(request));
        Optional<Session> session = accounts.current();
        if (session.isEmpty() || !session.get().user().authorizedUseAcknowledged()) {
            throw new ScanException(Kind.NOT_ACKNOWLEDGED,
                    "Scanning needs your confirmation that you may test this network.",
                    "Confirm the authorised-use notice first; it opens from the account menu.");
        }
        if (planned.plan().needsPublicConfirmation() && !request.publicTargetsConfirmed()) {
            throw new ScanException(Kind.PUBLIC_TARGETS_NOT_CONFIRMED,
                    String.join(", ", planned.plan().publicTargets()) + " is outside your own network.",
                    "Scan it only if you are allowed to, and confirm that you are.");
        }
        SampleScanJob job;
        synchronized (lock) {
            if (running != null) {
                throw new ScanException(Kind.ALREADY_RUNNING, "Another scan is still running.",
                        "Wait for it to finish, or stop it first.");
            }
            job = new SampleScanJob(request, planned, devices, listener, events, time, this::finished);
            running = job;
        }
        events.publish(new ScanStarted(job.id(), request, time.now()));
        job.begin();
        return job;
    }

    @Override
    public Optional<ScanJob> running() {
        synchronized (lock) {
            return Optional.ofNullable(running);
        }
    }

    private void finished(SampleScanJob job) {
        synchronized (lock) {
            if (running == job) {
                running = null;
            }
        }
    }

    @Override
    public void close() {
        signOuts.close();
        running().ifPresent(ScanJob::cancel);
    }
}
