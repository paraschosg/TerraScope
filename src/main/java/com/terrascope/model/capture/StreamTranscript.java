package com.terrascope.model.capture;

import java.util.List;

/**
 * The payload of one conversation in order.
 *
 * @param truncated true when the stream was longer than the requested limit
 */
public record StreamTranscript(ConversationStat conversation, List<StreamChunk> chunks, boolean truncated) {

    public StreamTranscript {
        chunks = List.copyOf(chunks);
    }
}
