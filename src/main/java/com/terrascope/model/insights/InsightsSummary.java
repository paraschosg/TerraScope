package com.terrascope.model.insights;

import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;

import java.util.List;

/**
 * What an account has learned, for the dashboard. Lists are ordered most significant first and
 * are already limited to what a dashboard shows (about ten entries each).
 *
 * @param activity       one entry per day of the period, oldest first, days without activity included
 * @param topProtocols   by packets, from capture summaries
 * @param topTalkers     addresses by bytes, from capture summaries
 * @param topServices    service names by number of hosts offering them, from scans
 * @param topPorts       open ports by number of hosts, from scans; name is e.g. "443/tcp"
 * @param newDevices     devices first seen in the period, newest first
 * @param recentFindings most severe first
 */
public record InsightsSummary(
        Period period,
        Totals totals,
        List<DailyActivity> activity,
        List<NamedCount> topProtocols,
        List<NamedCount> topTalkers,
        List<NamedCount> topServices,
        List<NamedCount> topPorts,
        List<Device> newDevices,
        List<Finding> recentFindings,
        List<ToolUsage> toolUsage) {

    public InsightsSummary {
        activity = List.copyOf(activity);
        topProtocols = List.copyOf(topProtocols);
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
