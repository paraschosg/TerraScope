package com.terrascope.model.insights;

import java.time.Duration;

/**
 * How much a tool (screen) was used.
 *
 * @param viewId one of the ids in {@code com.terrascope.ui.shell.ViewIds}; the UI shows the title
 *               it knows for that id
 */
public record ToolUsage(String viewId, Duration totalTime, int timesOpened) {
}
