package com.terrascope.ui.capture;

import com.terrascope.model.capture.StreamChunk;
import com.terrascope.model.capture.StreamTranscript;

import java.util.ArrayList;
import java.util.List;

/**
 * A followed stream cut into display lines, as text or as hex. Built off the JavaFX thread; the
 * dialog shows the lines in a virtualised list so a megabyte of payload stays cheap.
 */
final class StreamLines {

    /** Characters per text line before it wraps. */
    static final int TEXT_WIDTH = 110;
    static final int HEX_BYTES = 16;

    /**
     * One display line.
     *
     * @param fromA true when endpoint A sent it
     * @param first true for the first line of a chunk: it carries the A or B mark
     */
    record Line(boolean fromA, boolean first, String text) {
    }

    private StreamLines() {
    }

    /** Payload as text: printable ASCII kept, line breaks honoured, everything else as '.'. */
    static List<Line> text(StreamTranscript transcript) {
        List<Line> lines = new ArrayList<>();
        for (StreamChunk chunk : transcript.chunks()) {
            StringBuilder line = new StringBuilder();
            boolean first = true;
            byte[] data = chunk.data();
            for (int i = 0; i < data.length; i++) {
                int c = data[i] & 0xff;
                if (c == '\n') {
                    lines.add(new Line(chunk.fromA(), first, line.toString()));
                    first = false;
                    line.setLength(0);
                    continue;
                }
                if (c == '\r') {
                    continue;
                }
                line.append(c == '\t' ? ' ' : CaptureText.printable(data[i]));
                if (line.length() >= TEXT_WIDTH) {
                    lines.add(new Line(chunk.fromA(), first, line.toString()));
                    first = false;
                    line.setLength(0);
                }
            }
            if (!line.isEmpty() || first) {
                lines.add(new Line(chunk.fromA(), first, line.toString()));
            }
        }
        return List.copyOf(lines);
    }

    /** Payload as hex: offset within its direction, 16 bytes, their ASCII. */
    static List<Line> hex(StreamTranscript transcript) {
        List<Line> lines = new ArrayList<>();
        int offsetA = 0;
        int offsetB = 0;
        for (StreamChunk chunk : transcript.chunks()) {
            byte[] data = chunk.data();
            int base = chunk.fromA() ? offsetA : offsetB;
            for (int from = 0; from < data.length; from += HEX_BYTES) {
                int to = Math.min(data.length, from + HEX_BYTES);
                StringBuilder line = new StringBuilder(CaptureText.hexOffset(base + from)).append("  ");
                for (int i = from; i < from + HEX_BYTES; i++) {
                    line.append(i < to ? CaptureText.hexByte(data[i]) : "  ").append(i == from + 7 ? "  " : " ");
                }
                line.append(' ');
                for (int i = from; i < to; i++) {
                    line.append(CaptureText.printable(data[i]));
                }
                lines.add(new Line(chunk.fromA(), from == 0, line.toString()));
            }
            if (chunk.fromA()) {
                offsetA += data.length;
            } else {
                offsetB += data.length;
            }
        }
        return List.copyOf(lines);
    }

    /** Payload bytes sent by A (index 0) and by B (index 1). */
    static long[] bytes(StreamTranscript transcript) {
        long[] sums = new long[2];
        for (StreamChunk chunk : transcript.chunks()) {
            sums[chunk.fromA() ? 0 : 1] += chunk.data().length;
        }
        return sums;
    }
}
