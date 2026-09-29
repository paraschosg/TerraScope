package com.terrascope.service;

import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.model.capture.InterfaceActivity;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Captures packets and opens capture files. Thread-safe. Methods may block and belong off the
 * JavaFX thread unless stated. Publishes {@code CaptureStarted}, {@code TrafficTick} and
 * {@code CaptureStopped}.
 */
public interface CaptureService {

    /** Whether live capture is possible (capture driver installed and loadable). Opening files always works. */
    Availability availability();

    /** Adapters, the one carrying the default route first. */
    List<CaptureInterface> interfaces() throws CaptureException;

    /**
     * Watches traffic on all adapters for the interface picker, about once per second, until the
     * returned handle is closed. The listener runs on a background thread.
     */
    AutoCloseable watchActivity(Consumer<List<InterfaceActivity>> listener) throws CaptureException;

    /** Checks a BPF capture filter without capturing. Empty = valid (blank is valid). */
    Optional<FilterProblem> checkCaptureFilter(String captureFilter);

    /** Checks a display filter. Empty = valid (blank is valid). Does not block. */
    Optional<FilterProblem> checkDisplayFilter(String displayFilter);

    /** The fields the display filter understands. Does not block. */
    List<FilterField> displayFilterFields();

    /**
     * Starts a live capture and returns at once.
     *
     * @throws CaptureException DRIVER_MISSING, NEEDS_ADMINISTRATOR, INTERFACE_NOT_FOUND,
     *                          INVALID_CAPTURE_FILTER, NOT_ACKNOWLEDGED or FAILED
     */
    CaptureSession start(CaptureOptions options, CaptureListener listener) throws CaptureException;

    /** Opens a .pcap (or .pcapng) file and starts reading it in the background. */
    CaptureSession open(Path file, CaptureListener listener) throws CaptureException;
}
