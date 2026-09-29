package com.terrascope.model.insights;

import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;

import java.util.List;

/**
 * What an account has learned, for the dashboard. Lists are ordered most significant first and,
 * except {@code activity} and {@code protocolMix}, limited to about ten entries.
 *
 * @param activity       one entry per day of the period, oldest first, days without activity
 *                       included; for ALL_TIME from the first recorded day
 * @param protocolMix    every protocol family with traffic in the period, by packets, from
 *                       capture summaries
 * @param topTalkers     addresses by bytes, from capture summaries
 * @param topServices    service names by number of devices offering them, from scans
 * @param topPorts       open ports by number of devices, from scans; name is e.g. "443/tcp"
 * @param newDevices     devices first seen in the period, newest first
 * @param recentFindings most severe first
 */
public record InsightsSummary(
        Period period,
        Totals totals,
        List<DailyActivity> activity,
        List<ProtocolShare> protocolMix,
        List<NamedCount> topTalkers,
        List<NamedCount> topServices,
        List<NamedCount> topPorts,
        List<Device> newDevices,
        List<Finding> recentFindings,
        List<ToolUsage> toolUsage) {

    public InsightsSummary {
        activity = List.copyOf(activity);
        protocolMix = List.copyOf(protocolMix);
        topTalkers = List.copyOf(topTalkers);
        topServices = List.copyOf(topServices);
        topPorts = List.copyOf(topPorts);
        newDevices = List.copyOf(newDevices);
        recentFindings = List.copyOf(recentFindings);
        toolUsage = List.copyOf(toolUsage);
    }

    public static InsightsSummary empty(Period period) {
        return new InsightsSummary(period, Totals.none(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of());
    }
}
