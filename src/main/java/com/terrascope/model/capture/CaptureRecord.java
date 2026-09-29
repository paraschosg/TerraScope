package com.terrascope.model.capture;

/** One line of the capture history. */
public record CaptureRecord(long id, CaptureSummary summary) {
}
