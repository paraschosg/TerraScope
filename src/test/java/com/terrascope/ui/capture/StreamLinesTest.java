package com.terrascope.ui.capture;

import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.StreamChunk;
import com.terrascope.model.capture.StreamTranscript;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StreamLinesTest {

    private static final ConversationStat HTTP = new ConversationStat("192.168.1.42", 53646, "23.200.156.40", 80,
            ProtocolKind.HTTP, 5, 4, 300, 200, 0, 1);

    private static StreamChunk chunk(boolean fromA, String text) {
        return new StreamChunk(fromA, 0, text.getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    void textKeepsLinesAndMarksTheFirstLineOfEachChunk() {
        StreamTranscript t = new StreamTranscript(HTTP, List.of(
                chunk(true, "GET / HTTP/1.1\r\nHost: x\r\n\r\n"),
                chunk(false, "HTTP/1.1 200 OK\r\n\tbody\u0001")), false);
        List<StreamLines.Line> lines = StreamLines.text(t);
        assertEquals(List.of(
                new StreamLines.Line(true, true, "GET / HTTP/1.1"),
                new StreamLines.Line(true, false, "Host: x"),
                new StreamLines.Line(true, false, ""),
                new StreamLines.Line(false, true, "HTTP/1.1 200 OK"),
                new StreamLines.Line(false, false, " body.")), lines);
    }

    @Test
    void longTextWraps() {
        String longLine = "x".repeat(StreamLines.TEXT_WIDTH + 5);
        List<StreamLines.Line> lines = StreamLines.text(new StreamTranscript(HTTP, List.of(chunk(true, longLine)), false));
        assertEquals(2, lines.size());
        assertEquals(StreamLines.TEXT_WIDTH, lines.get(0).text().length());
        assertTrue(lines.get(0).first());
        assertFalse(lines.get(1).first());
        assertEquals("xxxxx", lines.get(1).text());
    }

    @Test
    void hexCountsOffsetsPerDirection() {
        StreamTranscript t = new StreamTranscript(HTTP, List.of(
                chunk(true, "ABCDEFGHIJKLMNOPQ"),
                chunk(false, "hi"),
                chunk(true, "Z")), false);
        List<StreamLines.Line> lines = StreamLines.hex(t);
        assertEquals(4, lines.size());
        assertTrue(lines.get(0).text().startsWith("0000  41 42 43 44 45 46 47 48  49 4a"));
        assertTrue(lines.get(0).text().endsWith("ABCDEFGHIJKLMNOP"));
        assertTrue(lines.get(1).text().startsWith("0010  51 "));
        assertFalse(lines.get(1).first());
        assertTrue(lines.get(2).text().startsWith("0000  68 69"));
        assertTrue(lines.get(3).text().startsWith("0011  5a"), lines.get(3).text());
        assertTrue(lines.get(3).fromA());
    }

    @Test
    void bytesPerSide() {
        StreamTranscript t = new StreamTranscript(HTTP, List.of(chunk(true, "abc"), chunk(false, "de"), chunk(true, "f")), true);
        assertArrayEquals(new long[] {4, 2}, StreamLines.bytes(t));
    }

    @Test
    void emptyChunkStillGetsItsMark() {
        List<StreamLines.Line> lines = StreamLines.text(new StreamTranscript(HTTP, List.of(chunk(false, "")), false));
        assertEquals(List.of(new StreamLines.Line(false, true, "")), lines);
    }
}
