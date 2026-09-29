package com.terrascope.model.insights;

import java.time.Duration;

/**
 * How much a tool (screen) was used.
 *
 * @param viewId one of the ids in {@code com.terrascope.ui.shell.ViewIds}
 */
public record ToolUsage(String viewId, String name, Duration totalTime, int timesOpened) {
}
