package com.terrascope.model.scan;

import java.util.List;

/** What changed between an older and a newer scan of the same targets. */
public record ScanDiff(
        long olderScanId,
        long newerScanId,
        List<Host> newHosts,
        List<Host> goneHosts,
        List<PortChange> portChanges) {

    public ScanDiff {
        newHosts = List.copyOf(newHosts);
        goneHosts = List.copyOf(goneHosts);
        portChanges = List.copyOf(portChanges);
    }

    public boolean unchanged() {
        return newHosts.isEmpty() && goneHosts.isEmpty() && portChanges.isEmpty();
    }
}
