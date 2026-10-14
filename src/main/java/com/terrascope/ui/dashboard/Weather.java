package com.terrascope.ui.dashboard;

import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Severity;
import com.terrascope.ui.kit.Formats;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The network weather: one glanceable verdict for the dashboard. Stormy when something serious
 * happened (a high-severity alert in the last day, or a high finding in the last week); unsettled
 * for medium alerts, medium findings or devices first seen in the last day; calm otherwise. Pure.
 */
final class Weather {

    enum Sky {
        CALM("Calm"), UNSETTLED("Unsettled"), STORMY("Stormy");

        final String label;

        Sky(String label) {
            this.label = label;
        }
    }

    /** The verdict, a one-line headline and up to three reasons, most serious first. */
    record Forecast(Sky sky, String headline, List<String> reasons) {
        Forecast {
            reasons = List.copyOf(reasons);
        }
    }

    static final Duration RECENT = Duration.ofHours(24);

    private Weather() {
    }

    /**
     * @param weekFindings scan findings of the last seven days
     * @param newDevices   devices first seen recently, newest first
     * @param alerts       intrusion-detection alerts of the current session (empty when none ran)
     */
    static Forecast of(List<Finding> weekFindings, List<Device> newDevices, List<IdsAlert> alerts, Instant now) {
        Instant since = now.minus(RECENT);
        long highAlerts = alerts.stream().filter(a -> a.severity() == IdsAlert.Severity.HIGH)
                .filter(a -> a.lastSeen().isAfter(since)).count();
        long mediumAlerts = alerts.stream().filter(a -> a.severity() == IdsAlert.Severity.MEDIUM)
                .filter(a -> a.lastSeen().isAfter(since)).count();
        long highFindings = weekFindings.stream().filter(f -> f.severity() == Severity.HIGH).count();
        long mediumFindings = weekFindings.stream().filter(f -> f.severity() == Severity.MEDIUM).count();
        long fresh = newDevices.stream().filter(d -> d.firstSeen() != null && d.firstSeen().isAfter(since)).count();

        List<String> reasons = new ArrayList<>();
        if (highAlerts > 0) {
            reasons.add(Formats.plural(highAlerts, "high-severity alert", "high-severity alerts") + " in the last day");
        }
        if (highFindings > 0) {
            reasons.add(Formats.plural(highFindings, "serious scan finding", "serious scan findings") + " this week");
        }
        if (mediumAlerts > 0) {
            reasons.add(Formats.plural(mediumAlerts, "medium alert", "medium alerts") + " in the last day");
        }
        if (fresh > 0) {
            reasons.add(Formats.plural(fresh, "new device", "new devices") + " in the last day");
        }
        if (mediumFindings > 0) {
            reasons.add(Formats.plural(mediumFindings, "scan finding", "scan findings") + " worth a look this week");
        }
        Sky sky = highAlerts > 0 || highFindings > 0 ? Sky.STORMY
                : mediumAlerts > 0 || mediumFindings > 0 || fresh > 0 ? Sky.UNSETTLED : Sky.CALM;
        String headline = switch (sky) {
            case STORMY -> "Something needs your attention";
            case UNSETTLED -> "A few things are worth a look";
            case CALM -> "Nothing unusual";
        };
        if (reasons.isEmpty()) {
            reasons.add(alerts.isEmpty() ? "No serious findings this week and no new devices today"
                    : "No alerts in the last day, no serious findings, no new devices");
        }
        return new Forecast(sky, headline, reasons.subList(0, Math.min(3, reasons.size())));
    }
}
