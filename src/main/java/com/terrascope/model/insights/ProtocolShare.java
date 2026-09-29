package com.terrascope.model.insights;

import com.terrascope.model.capture.ProtocolFamily;

/** Traffic of one protocol family, summed over the capture summaries of a period. */
public record ProtocolShare(ProtocolFamily family, long packets, long bytes) {
}
