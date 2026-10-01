package com.terrascope.scan.builtin;

import com.terrascope.model.scan.PortState;

import java.io.IOException;
import java.net.BindException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedByInterruptException;
import java.util.Locale;

/**
 * What one connection attempt says about a port.
 *
 * <p>Decided by the class of the exception first and by its message second. The messages are
 * constants compiled into the JDK ("Connection refused", "Connection timed out", …) and do not
 * change with the display language of Windows.
 *
 * <p><b>Refused or silent on Windows.</b> When a device refuses a connection, Windows repeats the
 * attempt before it reports the refusal, which can take about two seconds. An attempt that was
 * given less than {@link #REFUSAL_VISIBLE_AFTER_MILLIS} and ran out of time therefore cannot tell
 * a port that refuses from one that stays silent, and is reported as
 * {@link PortState#CLOSED_FILTERED}; with a longer wait, silence is {@link PortState#FILTERED}.
 * This figure comes from the architecture decisions; the scan engine itself has only ever
 * measured refusals on the loopback adapter, where they arrive at once.
 *
 * @param state         what the port is
 * @param reason        machine-readable reason, as in {@code PortResult.reason}
 * @param worthRetrying true when another attempt may give a better answer: silence, or a problem
 *                      of this computer that may pass
 * @param localProblem  true when the attempt failed on this computer and says nothing about the target
 */
public record ConnectOutcome(PortState state, String reason, boolean worthRetrying, boolean localProblem) {

    public static final int REFUSAL_VISIBLE_AFTER_MILLIS = 2_100;

    public static final ConnectOutcome OPEN = new ConnectOutcome(PortState.OPEN, "syn-ack", false, false);
    public static final ConnectOutcome REFUSED = new ConnectOutcome(PortState.CLOSED, "conn-refused", false, false);
    /**
     * The operating system handed out the target's own port number for the outgoing connection,
     * which then "succeeds" against itself although nothing listens. Only happens when scanning
     * this computer.
     */
    public static final ConnectOutcome SELF_CONNECT = new ConnectOutcome(PortState.CLOSED, "self-connect", false, false);
    public static final ConnectOutcome CANCELLED = new ConnectOutcome(PortState.UNKNOWN, "cancelled", false, false);

    /**
     * @param timeoutMillis the wait the attempt was given
     * @param lateRefusals  true on Windows, where a refusal can take longer than a short wait
     */
    public static ConnectOutcome silent(int timeoutMillis, boolean lateRefusals) {
        boolean mayHaveRefused = lateRefusals && timeoutMillis < REFUSAL_VISIBLE_AFTER_MILLIS;
        return new ConnectOutcome(mayHaveRefused ? PortState.CLOSED_FILTERED : PortState.FILTERED, "no-response",
                true, false);
    }

    public static ConnectOutcome of(IOException failure, int timeoutMillis, boolean lateRefusals) {
        String message = failure.getMessage() == null ? "" : failure.getMessage().toLowerCase(Locale.ROOT);
        if (failure instanceof SocketTimeoutException) {
            return silent(timeoutMillis, lateRefusals);
        }
        if (failure instanceof ClosedByInterruptException || message.contains("closed by interrupt")
                || message.equals("socket closed")) {
            return CANCELLED;
        }
        if (failure instanceof BindException) {
            return localProblem("no-local-port");
        }
        if (failure instanceof NoRouteToHostException) {
            return unreachable("host-unreach");
        }
        if (message.contains("refused") || message.contains("connection reset")) {
            return REFUSED;
        }
        if (failure instanceof ConnectException && message.contains("timed out")) {
            return silent(timeoutMillis, lateRefusals);
        }
        if (message.contains("unreachable")) {
            return unreachable("net-unreach");
        }
        if (message.contains("permission denied")) {
            return new ConnectOutcome(PortState.UNKNOWN, "local-error:permission-denied", false, true);
        }
        if (message.contains("no buffer space") || message.contains("too many open files")) {
            return localProblem("out-of-sockets");
        }
        if (failure instanceof ConnectException) {
            return new ConnectOutcome(PortState.FILTERED, "connect-failed", false, false);
        }
        return localProblem(failure.getClass().getSimpleName());
    }

    private static ConnectOutcome unreachable(String reason) {
        return new ConnectOutcome(PortState.FILTERED, reason, false, false);
    }

    private static ConnectOutcome localProblem(String what) {
        return new ConnectOutcome(PortState.UNKNOWN, "local-error:" + what, true, true);
    }

    public boolean cancelled() {
        return this == CANCELLED;
    }
}
