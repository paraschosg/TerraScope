package com.terrascope.service;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanResult;

import java.util.List;
import java.util.Optional;

/**
 * Past scans and capture sessions of the current account. Thread-safe. Methods read storage and
 * belong off the JavaFX thread. Everything is empty while nobody is signed in.
 */
public interface HistoryService {

    /**
     * Newest first.
     *
     * @param query matches targets, host addresses, host names and service names; blank = all
     */
    List<ScanRecord> scans(String query, int limit, int offset);

    Optional<ScanResult> scan(long scanId);

    Optional<ScanRecord> scanByJobId(String jobId);

    /** The most recent earlier scan with the same targets. */
    Optional<ScanRecord> previousOf(long scanId);

    /** Differences from {@code olderScanId} to {@code newerScanId}; empty when either is unknown. */
    Optional<ScanDiff> diff(long olderScanId, long newerScanId);

    void deleteScan(long scanId);

    /** Newest first. */
    List<CaptureRecord> captures(int limit, int offset);

    void deleteCapture(long captureId);
}
