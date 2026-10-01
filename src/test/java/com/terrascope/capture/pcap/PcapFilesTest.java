package com.terrascope.capture.pcap;

import com.terrascope.capture.store.RawPacket;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PcapFilesTest {

    @TempDir
    Path folder;

    private static byte[] header(ByteOrder order, int magic, int snapLength, int linkType) {
        return ByteBuffer.allocate(24).order(order).putInt(magic).putShort((short) 2).putShort((short) 4)
                .putInt(0).putInt(0).putInt(snapLength).putInt(linkType).array();
    }

    private static byte[] record(ByteOrder order, long seconds, long fraction, int captured, int original,
                                 byte[] data) {
        ByteBuffer buffer = ByteBuffer.allocate(16 + data.length).order(order);
        buffer.putInt((int) seconds).putInt((int) fraction).putInt(captured).putInt(original).put(data);
        return buffer.array();
    }

    private Path file(byte[]... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part);
        }
        Path file = Files.createTempFile(folder, "test", ".pcap");
        Files.write(file, out.toByteArray());
        return file;
    }

    @ParameterizedTest
    @CsvSource({"LITTLE_ENDIAN, false", "LITTLE_ENDIAN, true", "BIG_ENDIAN, false", "BIG_ENDIAN, true"})
    void readsBothMagicsInBothByteOrders(String orderName, boolean nanoseconds) throws IOException {
        ByteOrder order = orderName.equals("BIG_ENDIAN") ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
        int magic = nanoseconds ? PcapReader.MAGIC_NANOSECONDS : PcapReader.MAGIC_MICROSECONDS;
        long fraction = nanoseconds ? 999_999_999 : 999_999;
        byte[] data = {1, 2, 3, 4};
        Path file = file(header(order, magic, 65535, 1), record(order, 1_700_000_000L, fraction, 4, 1500, data),
                record(order, 0xffff_fff0L, 0, 4, 2, data));
        try (PcapReader reader = PcapReader.open(file)) {
            assertEquals(1, reader.linkType());
            assertEquals(nanoseconds, reader.nanoseconds());
            assertEquals(order, reader.byteOrder());
            RawPacket first = reader.next();
            assertEquals(1_700_000_000L * 1_000_000_000L + (nanoseconds ? 999_999_999 : 999_999_000),
                    first.timestampNanos());
            assertEquals(1500, first.originalLength());
            assertArrayEquals(data, first.data());
            RawPacket second = reader.next();
            assertEquals(0xffff_fff0L * 1_000_000_000L, second.timestampNanos(), "seconds are unsigned");
            assertEquals(4, second.originalLength(), "an original length below the captured one is raised");
            assertNull(reader.next());
            assertFalse(reader.cutShort());
        }
    }

    @Test
    void writerAndReaderRoundTripKeepsLengthsAndNanoseconds() throws IOException {
        Path file = folder.resolve("round.pcap");
        List<RawPacket> written = new ArrayList<>();
        long[] times = {1_700_000_000_000_000_000L, 1_700_000_000_999_999_999L, 1_700_000_001_000_000_000L, 0L};
        for (int i = 0; i < times.length; i++) {
            byte[] data = new byte[10 + i];
            data[0] = (byte) i;
            written.add(new RawPacket(times[i], 9000 + i, data));
        }
        try (PcapWriter writer = new PcapWriter(Files.newOutputStream(file), 0)) {
            for (RawPacket packet : written) {
                writer.write(packet.timestampNanos(), packet.originalLength(), packet.data());
            }
        }
        try (PcapReader reader = PcapReader.open(file)) {
            assertEquals(0, reader.linkType());
            assertTrue(reader.nanoseconds());
            for (RawPacket expected : written) {
                RawPacket read = reader.next();
                assertEquals(expected.timestampNanos(), read.timestampNanos());
                assertEquals(expected.originalLength(), read.originalLength());
                assertArrayEquals(expected.data(), read.data());
            }
            assertNull(reader.next());
        }
    }

    @Test
    void absurdLengthsDoNotAllocate() throws IOException {
        ByteOrder order = ByteOrder.LITTLE_ENDIAN;
        Path file = file(header(order, PcapReader.MAGIC_MICROSECONDS, Integer.MAX_VALUE, 1),
                record(order, 1, 0, 0x7fff_ffff, 0x7fff_ffff, new byte[0]));
        try (PcapReader reader = PcapReader.open(file)) {
            PcapFormatException e = assertThrows(PcapFormatException.class, reader::next);
            assertTrue(e.getMessage().contains("damaged"), e.getMessage());
        }
        Path negative = file(header(order, PcapReader.MAGIC_MICROSECONDS, -1, 1),
                record(order, 1, 0, -1, -1, new byte[0]));
        try (PcapReader reader = PcapReader.open(negative)) {
            assertThrows(PcapFormatException.class, reader::next);
        }
    }

    @Test
    void recordCutOffByTheEndOfTheFileEndsIt() throws IOException {
        ByteOrder order = ByteOrder.LITTLE_ENDIAN;
        byte[] whole = record(order, 1, 0, 8, 8, new byte[8]);
        byte[] cut = new byte[20];
        System.arraycopy(whole, 0, cut, 0, 20);
        try (PcapReader reader = PcapReader.open(file(header(order, PcapReader.MAGIC_MICROSECONDS, 64, 1), whole,
                cut))) {
            assertEquals(8, reader.next().data().length);
            assertNull(reader.next());
            assertTrue(reader.cutShort());
        }
        try (PcapReader reader = PcapReader.open(file(header(order, PcapReader.MAGIC_MICROSECONDS, 64, 1),
                new byte[7]))) {
            assertNull(reader.next());
            assertTrue(reader.cutShort());
        }
    }

    @Test
    void filesThatAreNotClassicPcap() throws IOException {
        assertEquals("The file is empty",
                assertThrows(PcapFormatException.class, () -> PcapReader.open(file())).getMessage());
        assertEquals(PcapReader.Format.EMPTY, PcapReader.formatOf(file()));
        assertThrows(PcapFormatException.class, () -> PcapReader.open(file(new byte[10])));
        Path text = file("hello, this is not a capture at all".getBytes());
        assertEquals(PcapReader.Format.UNKNOWN, PcapReader.formatOf(text));
        assertTrue(assertThrows(PcapFormatException.class, () -> PcapReader.open(text)).getMessage()
                .contains("not a pcap"));
        Path pcapng = file(ByteBuffer.allocate(28).putInt(PcapReader.MAGIC_PCAPNG).array());
        assertEquals(PcapReader.Format.PCAPNG, PcapReader.formatOf(pcapng));
        assertTrue(assertThrows(PcapFormatException.class, () -> PcapReader.open(pcapng)).getMessage()
                .contains("pcapng"));
        assertEquals(PcapReader.Format.PCAP, PcapReader.formatOf(file(header(ByteOrder.BIG_ENDIAN,
                PcapReader.MAGIC_NANOSECONDS, 1, 1))));
    }
}
