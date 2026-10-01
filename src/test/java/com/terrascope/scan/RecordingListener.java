package com.terrascope.scan;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanListener;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Records every call of a scan listener and notices calls that break the listener contract. */
public class RecordingListener implements ScanListener {

    public final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    public final List<ScanProgress> progress = Collections.synchronizedList(new ArrayList<>());
    public final List<Host> hosts = Collections.synchronizedList(new ArrayList<>());
    public final List<String> logs = Collections.synchronizedList(new ArrayList<>());
    public final List<String> warnings = Collections.synchronizedList(new ArrayList<>());
    public final List<ScanException> failures = Collections.synchronizedList(new ArrayList<>());
    public final CompletableFuture<ScanResult> finished = new CompletableFuture<>();
    public final AtomicInteger finishedCalls = new AtomicInteger();
    /** Set when two calls overlapped or a call came after onFinished. */
    public final AtomicBoolean contractBroken = new AtomicBoolean();
    public final List<String> problems = Collections.synchronizedList(new ArrayList<>());

    private final AtomicBoolean inCall = new AtomicBoolean();

    private void enter(String call) {
        if (!inCall.compareAndSet(false, true)) {
            breakContract(call + " overlapped another call");
        }
        if (finished.isDone()) {
            breakContract(call + " after onFinished");
        }
        calls.add(call);
    }

    private void leave() {
        inCall.set(false);
    }

    private void breakContract(String problem) {
        contractBroken.set(true);
        problems.add(problem);
    }

    @Override
    public void onProgress(ScanProgress snapshot) {
        enter("progress");
        progress.add(snapshot);
        leave();
    }

    @Override
    public void onHost(Host host) {
        enter("host");
        hosts.add(host);
        leave();
    }

    @Override
    public void onLog(String line) {
        enter("log");
        logs.add(line);
        leave();
    }

    @Override
    public void onWarning(String message) {
        enter("warning");
        warnings.add(message);
        leave();
    }

    @Override
    public void onFailed(ScanException problem) {
        enter("failed");
        failures.add(problem);
        leave();
    }

    @Override
    public void onFinished(ScanResult result) {
        enter("finished");
        finishedCalls.incrementAndGet();
        leave();
        finished.complete(result);
    }

    public ScanResult awaitFinished(Duration limit) throws Exception {
        return finished.get(limit.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** The last snapshot of every host, by address. */
    public Host lastSnapshotOf(String address) {
        synchronized (hosts) {
            return hosts.reversed().stream().filter(host -> host.address().equals(address)).findFirst()
                    .orElseThrow(() -> new AssertionError("no snapshot of " + address));
        }
    }
}
