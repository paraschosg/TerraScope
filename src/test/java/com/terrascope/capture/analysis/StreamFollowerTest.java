package com.terrascope.capture.analysis;

import com.terrascope.capture.TestStores;
import com.terrascope.capture.store.Packets;
import com.terrascope.model.capture.StreamChunk;
import com.terrascope.model.capture.StreamTranscript;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.SYN;
import static com.terrascope.capture.TestPackets.ascii;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.tcpFromB;
import static com.terrascope.capture.TestPackets.udpFromA;
import static com.terrascope.capture.TestPackets.udpFromB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StreamFollowerTest {

    @TempDir
    Path folder;

    private static String text(StreamChunk chunk) {
        return new String(chunk.data(), StandardCharsets.US_ASCII);
    }

    private static List<String> texts(StreamTranscript transcript) {
        return transcript.chunks().stream().map(chunk -> (chunk.fromA() ? "A:" : "B:") + text(chunk)).toList();
    }

    @Test
    void outOfOrderRetransmittedAndOverlappingSegmentsAreReassembled() {
        List<byte[]> packets = List.of(
                tcpFromA(80, 1000, 0, SYN, new byte[0]),
                tcpFromB(80, 5000, 1001, SYN | ACK, new byte[0]),
                tcpFromA(80, 1007, 5001, PSH | ACK, ascii("world")),
                tcpFromA(80, 1001, 5001, PSH | ACK, ascii("hello ")),
                tcpFromA(80, 1001, 5001, PSH | ACK, ascii("hello ")),
                tcpFromA(80, 1004, 5001, PSH | ACK, ascii("lo wor")),
                tcpFromB(80, 5001, 1012, PSH | ACK, ascii("ok")),
                tcpFromA(80, 1012, 5003, PSH | ACK, ascii("!")));
        try (Packets store = TestStores.ethernet(folder, packets)) {
            StreamTranscript transcript = StreamFollower.follow(store, store.conversationId(0), 1000);
            assertEquals(List.of("A:hello world", "B:ok", "A:!"), texts(transcript));
            assertFalse(transcript.truncated());
            assertEquals(6, transcript.conversation().packetsAToB());
            assertEquals(2, transcript.conversation().packetsBToA());
            assertEquals(51000, transcript.conversation().portA());
        }
    }

    @Test
    void sequenceNumbersWrapAround() {
        long start = 0xffff_fff0L;
        List<byte[]> packets = List.of(
                tcpFromA(443, start, 0, SYN, new byte[0]),
                tcpFromA(443, 1, 1, PSH | ACK, ascii("XYZ")),
                tcpFromA(443, start + 1, 1, PSH | ACK, ascii("0123456789abcdef")));
        try (Packets store = TestStores.ethernet(folder, packets)) {
            StreamTranscript transcript = StreamFollower.follow(store, store.conversationId(0), 1000);
            assertEquals(List.of("A:0123456789abcdefXYZ"), texts(transcript));
        }
    }

    @Test
    void streamFirstSeenInTheMiddle() {
        List<byte[]> packets = List.of(
                tcpFromB(22, 90_000, 7, PSH | ACK, ascii("SSH-2.0-x\r\n")),
                tcpFromA(22, 7, 90_011, PSH | ACK, ascii("SSH-2.0-y\r\n")));
        try (Packets store = TestStores.ethernet(folder, packets)) {
            StreamTranscript transcript = StreamFollower.follow(store, store.conversationId(0), 1000);
            assertEquals(List.of("A:SSH-2.0-x\r\n", "B:SSH-2.0-y\r\n"), texts(transcript));
            assertEquals("93.184.216.34", transcript.conversation().addressA(), "A sent the first packet seen");
        }
    }

    @Test
    void maxBytesIsHonoured() {
        List<byte[]> packets = List.of(
                tcpFromA(80, 1, 1, PSH | ACK, ascii("abcdef")),
                tcpFromB(80, 1, 7, PSH | ACK, ascii("ghij")));
        try (Packets store = TestStores.ethernet(folder, packets)) {
            StreamTranscript cut = StreamFollower.follow(store, store.conversationId(0), 8);
            assertEquals(List.of("A:abcdef", "B:gh"), texts(cut));
            assertTrue(cut.truncated());
            StreamTranscript none = StreamFollower.follow(store, store.conversationId(0), 0);
            assertTrue(none.chunks().isEmpty());
            assertTrue(none.truncated());
            assertFalse(StreamFollower.follow(store, store.conversationId(0), 10).truncated());
        }
    }

    @Test
    void udpComesInArrivalOrderOneChunkPerDatagram() {
        List<byte[]> packets = List.of(
                udpFromA(5000, 6000, ascii("one")),
                udpFromA(5000, 6000, ascii("two")),
                udpFromB(6000, 5000, ascii("three")),
                udpFromA(5000, 7000, ascii("other conversation")));
        try (Packets store = TestStores.ethernet(folder, packets)) {
            StreamTranscript transcript = StreamFollower.follow(store, store.conversationId(0), 1000);
            assertEquals(List.of("A:one", "A:two", "B:three"), texts(transcript));
            assertEquals(TestStores.START + TestStores.SPACING, transcript.chunks().get(1).timestampNanos());
        }
    }
}
