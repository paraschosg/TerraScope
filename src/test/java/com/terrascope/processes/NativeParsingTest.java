package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_CHAR_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_INT_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_LONG_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_SHORT_UNALIGNED;
import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeParsingTest {

    /** Writes one SYSTEM_PROCESS_INFORMATION at {@code at}, its name right after the fixed part. */
    private static void entry(MemorySegment buffer, long at, long next, long pid, long parent, String name, long create,
                              long user, long kernel, long privateWs, int threads, int handles, int session) {
        buffer.set(JAVA_INT_UNALIGNED, at + ProcessTable.NEXT_ENTRY_OFFSET, (int) next);
        buffer.set(JAVA_INT_UNALIGNED, at + ProcessTable.NUMBER_OF_THREADS, threads);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.WORKING_SET_PRIVATE, privateWs);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.CREATE_TIME, create);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.USER_TIME, user);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.KERNEL_TIME, kernel);
        long nameAt = at + ProcessTable.ENTRY_SIZE;
        for (int i = 0; i < name.length(); i++) {
            buffer.set(JAVA_CHAR_UNALIGNED, nameAt + i * 2L, name.charAt(i));
        }
        buffer.set(JAVA_SHORT_UNALIGNED, at + ProcessTable.IMAGE_NAME_LENGTH, (short) (name.length() * 2));
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.IMAGE_NAME_BUFFER, name.isEmpty() ? 0 : buffer.address() + nameAt);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.UNIQUE_PROCESS_ID, pid);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.PARENT_PROCESS_ID, parent);
        buffer.set(JAVA_INT_UNALIGNED, at + ProcessTable.HANDLE_COUNT, handles);
        buffer.set(JAVA_INT_UNALIGNED, at + ProcessTable.SESSION_ID, session);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.WORKING_SET, privateWs * 2);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.PAGEFILE_USAGE, privateWs + 1000);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.READ_TRANSFER, 111);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.WRITE_TRANSFER, 222);
        buffer.set(JAVA_LONG_UNALIGNED, at + ProcessTable.OTHER_TRANSFER, 333);
    }

    @Test
    void theProcessListIsReadEntryByEntry() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(2048, 8);
            long create = RawProcess.EPOCH_DIFFERENCE + 17_592_186_044_416L;
            entry(buffer, 0, 400, 0, 0, "", 0, 0, 900, 8192, 8, 0, 0);
            entry(buffer, 400, 400, 4, 0, "System", create, 0, 5_000, 16_384, 200, 6_000, 0);
            entry(buffer, 800, 0, 6100, 4120, "chrome.exe", create + 10_000, 30_000_000, 20_000_000, 300 << 20, 52, 2_210, 1);
            List<RawProcess> list = ProcessTable.parse(buffer);
            assertEquals(3, list.size());
            assertEquals("System Idle Process", list.get(0).name(), "the idle process has no name of its own");
            RawProcess chrome = list.get(2);
            assertEquals(6100, chrome.pid());
            assertEquals(4120, chrome.parentPid());
            assertEquals("chrome.exe", chrome.name());
            assertEquals(50_000_000, chrome.cpuTime());
            assertEquals(300L << 20, chrome.privateWorkingSet());
            assertEquals(600L << 20, chrome.workingSet());
            assertEquals((300L << 20) + 1000, chrome.committed());
            assertEquals(52, chrome.threads());
            assertEquals(2_210, chrome.handles());
            assertEquals(1, chrome.session());
            assertEquals(111, chrome.readBytes());
            assertEquals(222, chrome.writeBytes());
            assertEquals(1_759_218_605L, chrome.startedMillis(), "FILETIME 100 ns units since 1601 to ms since 1970");
            assertEquals("6100@1759218605", chrome.key());
            assertEquals(0, list.get(0).startedMillis());
        }
    }

    @Test
    void aNamePointingOutsideTheBufferIsIgnored() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(512, 8);
            entry(buffer, 0, 0, 10, 4, "x.exe", 0, 0, 0, 0, 1, 1, 1);
            buffer.set(JAVA_LONG_UNALIGNED, ProcessTable.IMAGE_NAME_BUFFER, 12345L);
            assertEquals("", ProcessTable.parse(buffer).getFirst().name());
        }
    }

    @Test
    void tcpAndUdpTablesAreRead() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment tcp4 = arena.allocate(4 + 2L * Sockets.TCP4_ROW, 8);
            tcp4.set(JAVA_INT_UNALIGNED, 0, 2);
            row4(tcp4, 4, 2, new int[]{0, 0, 0, 0}, 3000, new int[]{0, 0, 0, 0}, 0, 7420);
            row4(tcp4, 4 + Sockets.TCP4_ROW, 5, new int[]{192, 168, 1, 42}, 51022, new int[]{142, 250, 180, 4}, 443, 6100);
            MemorySegment tcp6 = arena.allocate(4 + Sockets.TCP6_ROW, 8);
            tcp6.set(JAVA_INT_UNALIGNED, 0, 1);
            tcp6.set(JAVA_BYTE, 4 + 15, (byte) 1); // ::1
            tcp6.set(JAVA_INT_UNALIGNED, 4 + 20, swap(8080));
            tcp6.set(JAVA_INT_UNALIGNED, 4 + 48, 2);
            tcp6.set(JAVA_INT_UNALIGNED, 4 + 52, 99);
            MemorySegment udp4 = arena.allocate(4 + Sockets.UDP4_ROW, 8);
            udp4.set(JAVA_INT_UNALIGNED, 0, 1);
            udp4.set(JAVA_INT_UNALIGNED, 4 + 4, swap(5353));
            udp4.set(JAVA_INT_UNALIGNED, 4 + 8, 1400);

            List<NetConnection> out = new ArrayList<>();
            Sockets.parseTcp4(tcp4, out);
            Sockets.parseTcp6(tcp6, out);
            Sockets.parseUdp4(udp4, out);
            Sockets.parseUdp6(MemorySegment.NULL, out);
            assertEquals(List.of(
                    new NetConnection("TCP", "0.0.0.0", 3000, "", 0, "Listening", 7420),
                    new NetConnection("TCP", "192.168.1.42", 51022, "142.250.180.4", 443, "Established", 6100),
                    new NetConnection("TCP", "::1", 8080, "", 0, "Listening", 99),
                    new NetConnection("UDP", "0.0.0.0", 5353, "", 0, "Bound", 1400)), out);
            assertEquals(true, out.getFirst().everyNetwork());
            assertEquals(true, out.get(2).loopback());
        }
    }

    private static void row4(MemorySegment table, long at, int state, int[] local, int localPort, int[] remote, int remotePort,
                             int pid) {
        table.set(JAVA_INT_UNALIGNED, at, state);
        for (int i = 0; i < 4; i++) {
            table.set(JAVA_BYTE, at + 4 + i, (byte) local[i]);
            table.set(JAVA_BYTE, at + 12 + i, (byte) remote[i]);
        }
        table.set(JAVA_INT_UNALIGNED, at + 8, swap(localPort));
        table.set(JAVA_INT_UNALIGNED, at + 16, swap(remotePort));
        table.set(JAVA_INT_UNALIGNED, at + 20, pid);
    }

    /** Ports are stored in network byte order. */
    private static int swap(int port) {
        return ((port & 0xFF) << 8) | ((port >> 8) & 0xFF);
    }

    @Test
    void ipv6AddressesAreShortened() {
        assertEquals("fe80::1c2b:0:0:1", Sockets.compress("fe80:0:0:0:1c2b:0:0:1"));
        assertEquals("::", Sockets.compress("0:0:0:0:0:0:0:0"));
        assertEquals("::1", Sockets.compress("0:0:0:0:0:0:0:1"));
        assertEquals("2a02:587::1", Sockets.compress("2a02:587:0:0:0:0:0:1"));
        assertEquals("1:0:2:0:3:0:4:0", Sockets.compress("1:0:2:0:3:0:4:0"), "single zero groups stay");
        assertEquals("Established", Sockets.tcpState(5));
        assertEquals("Time wait", Sockets.tcpState(11));
    }

    @Test
    void gpuEnginesAreSplitByProcess() {
        Map<String, Double> instances = Map.of(
                "pid_6140_luid_0x00000000_0x0000D1A5_phys_0_eng_0_engtype_3D", 30.0,
                "pid_6140_luid_0x00000000_0x0000D1A5_phys_0_eng_3_engtype_VideoDecode", 50.0,
                "pid_1100_luid_0x00000000_0x0000D1A5_phys_0_eng_0_engtype_3D", 25.0,
                "pid_1100_luid_0x00000000_0x0000D1A5_phys_0_eng_1_engtype_3D", 5.0,
                "something else", 99.0);
        Map<Long, Double> byPid = PerfCounters.gpuByProcess(instances);
        assertEquals(0.5, byPid.get(6140L), 1e-9, "the busiest engine type of the process");
        assertEquals(0.3, byPid.get(1100L), 1e-9, "engines of one type add up");
        assertEquals(0.6, PerfCounters.gpuTotal(instances), 1e-9, "3D over all processes: 30 + 25 + 5 %");
    }
}
