package com.terrascope.ui.processes;

import com.terrascope.model.process.ProcessInfo;
import com.terrascope.model.system.SystemUnits;

import java.util.Locale;

/** The words and number formats of the Processes screen. */
final class ProcessWords {

    static final String STARTING = "Reading the processes";
    static final String END_EXPLAIN = "It stops at once. Anything unsaved in it is lost, and it does not get a chance "
            + "to tidy up. Close it normally if you can.";

    private ProcessWords() {
    }

    /** "12.4 %", "0.3 %", "0 %". */
    static String cpu(double fraction) {
        double percent = fraction * 100;
        if (percent <= 0.04) {
            return "0 %";
        }
        return percent >= 10 ? String.format(Locale.ROOT, "%.0f %%", percent) : String.format(Locale.ROOT, "%.1f %%", percent);
    }

    /** Bytes per second; "0" for nothing. */
    static String rate(long bytesPerSecond) {
        return bytesPerSecond <= 0 ? "0" : SystemUnits.bytes(bytesPerSecond) + "/s";
    }

    static String gpu(double fraction) {
        return fraction < 0 ? "—" : cpu(fraction);
    }

    static String network(int connections, int listening) {
        if (connections == 0 && listening == 0) {
            return "";
        }
        if (listening == 0) {
            return Integer.toString(connections);
        }
        return connections + " · " + listening + " open";
    }

    /** "JLAPTOP\\alex" → "alex"; "NT AUTHORITY\\SYSTEM" → "SYSTEM". */
    static String user(String user) {
        int slash = user.lastIndexOf('\\');
        return slash < 0 ? user : user.substring(slash + 1);
    }

    /** "Google Chrome (chrome.exe, process 6100)". */
    static String identity(ProcessInfo p) {
        return p.displayName() + (p.description().isEmpty() ? "" : " (" + p.name() + ", process " + p.pid() + ")");
    }
}
