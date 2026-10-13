package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_INT_UNALIGNED;

/**
 * Every TCP connection and listening socket and every bound UDP port with its owning process, from
 * {@code GetExtendedTcpTable} / {@code GetExtendedUdpTable} (the tables {@code netstat -ano} prints).
 */
final class Sockets {

    static final int TCP4_ROW = 24;
    static final int TCP6_ROW = 56;
    static final int UDP4_ROW = 12;
    static final int UDP6_ROW = 28;

    private Sockets() {
    }

    static List<NetConnection> read(WinApi api) {
        List<NetConnection> all = new ArrayList<>();
        try (Arena arena = Arena.ofConfined()) {
            parseTcp4(table(api, arena, true, WinApi.AF_INET), all);
            parseTcp6(table(api, arena, true, WinApi.AF_INET6), all);
            parseUdp4(table(api, arena, false, WinApi.AF_INET), all);
            parseUdp6(table(api, arena, false, WinApi.AF_INET6), all);
        }
        return all;
    }

    private static MemorySegment table(WinApi api, Arena arena, boolean tcp, int family) {
        MemorySegment size = arena.allocate(JAVA_INT);
        size.set(JAVA_INT, 0, 0);
        try {
            for (int attempt = 0; attempt < 4; attempt++) {
                int bytes = size.get(JAVA_INT, 0);
                MemorySegment buffer = bytes == 0 ? MemorySegment.NULL : arena.allocate(bytes, 8);
                int result = tcp
                        ? (int) api.getExtendedTcpTable.invokeExact(buffer, size, 0, family, WinApi.TCP_TABLE_OWNER_PID_ALL, 0)
                        : (int) api.getExtendedUdpTable.invokeExact(buffer, size, 0, family, WinApi.UDP_TABLE_OWNER_PID, 0);
                if (result == 0) {
                    return buffer.equals(MemorySegment.NULL) ? MemorySegment.NULL : buffer;
                }
                if (result != WinApi.ERROR_INSUFFICIENT_BUFFER) {
                    return MemorySegment.NULL;
                }
                size.set(JAVA_INT, 0, size.get(JAVA_INT, 0) + 4096);
            }
        } catch (Throwable e) {
            return MemorySegment.NULL;
        }
        return MemorySegment.NULL;
    }

    static void parseTcp4(MemorySegment table, List<NetConnection> out) {
        for (long row = 4, i = 0, n = rows(table); i < n && row + TCP4_ROW <= table.byteSize(); i++, row += TCP4_ROW) {
            int state = table.get(JAVA_INT_UNALIGNED, row);
            out.add(new NetConnection("TCP", ipv4(table, row + 4), port(table, row + 8),
                    state == 2 ? "" : ipv4(table, row + 12), state == 2 ? 0 : port(table, row + 16),
                    tcpState(state), Integer.toUnsignedLong(table.get(JAVA_INT_UNALIGNED, row + 20))));
        }
    }

    static void parseTcp6(MemorySegment table, List<NetConnection> out) {
        for (long row = 4, i = 0, n = rows(table); i < n && row + TCP6_ROW <= table.byteSize(); i++, row += TCP6_ROW) {
            int state = table.get(JAVA_INT_UNALIGNED, row + 48);
            out.add(new NetConnection("TCP", ipv6(table, row), port(table, row + 20),
                    state == 2 ? "" : ipv6(table, row + 24), state == 2 ? 0 : port(table, row + 44),
                    tcpState(state), Integer.toUnsignedLong(table.get(JAVA_INT_UNALIGNED, row + 52))));
        }
    }

    static void parseUdp4(MemorySegment table, List<NetConnection> out) {
        for (long row = 4, i = 0, n = rows(table); i < n && row + UDP4_ROW <= table.byteSize(); i++, row += UDP4_ROW) {
            out.add(new NetConnection("UDP", ipv4(table, row), port(table, row + 4), "", 0, NetConnection.BOUND,
                    Integer.toUnsignedLong(table.get(JAVA_INT_UNALIGNED, row + 8))));
        }
    }

    static void parseUdp6(MemorySegment table, List<NetConnection> out) {
        for (long row = 4, i = 0, n = rows(table); i < n && row + UDP6_ROW <= table.byteSize(); i++, row += UDP6_ROW) {
            out.add(new NetConnection("UDP", ipv6(table, row), port(table, row + 20), "", 0, NetConnection.BOUND,
                    Integer.toUnsignedLong(table.get(JAVA_INT_UNALIGNED, row + 24))));
        }
    }

    private static long rows(MemorySegment table) {
        return table.equals(MemorySegment.NULL) || table.byteSize() < 4
                ? 0 : Integer.toUnsignedLong(table.get(JAVA_INT_UNALIGNED, 0));
    }

    /** Ports are stored in network byte order in the low 16 bits. */
    private static int port(MemorySegment table, long at) {
        int raw = table.get(JAVA_INT_UNALIGNED, at);
        return ((raw & 0xFF) << 8) | ((raw >> 8) & 0xFF);
    }

    private static String ipv4(MemorySegment table, long at) {
        return Byte.toUnsignedInt(table.get(JAVA_BYTE, at)) + "." + Byte.toUnsignedInt(table.get(JAVA_BYTE, at + 1)) + "."
                + Byte.toUnsignedInt(table.get(JAVA_BYTE, at + 2)) + "." + Byte.toUnsignedInt(table.get(JAVA_BYTE, at + 3));
    }

    private static String ipv6(MemorySegment table, long at) {
        byte[] bytes = new byte[16];
        for (int i = 0; i < 16; i++) {
            bytes[i] = table.get(JAVA_BYTE, at + i);
        }
        try {
            return compress(InetAddress.getByAddress(bytes).getHostAddress().replaceAll("%.*$", ""));
        } catch (UnknownHostException e) {
            return "";
        }
    }

    /** "fe80:0:0:0:1c2b:0:0:1" → "fe80::1c2b:0:0:1" (RFC 5952: the longest run of zero groups, if two or more). */
    static String compress(String full) {
        String[] groups = full.split(":", -1);
        if (groups.length != 8) {
            return full;
        }
        int bestStart = -1;
        int bestLength = 1;
        for (int i = 0; i < 8; ) {
            if (!groups[i].equals("0")) {
                i++;
                continue;
            }
            int j = i;
            while (j < 8 && groups[j].equals("0")) {
                j++;
            }
            if (j - i > bestLength) {
                bestStart = i;
                bestLength = j - i;
            }
            i = j;
        }
        if (bestStart < 0) {
            return full;
        }
        String head = String.join(":", java.util.Arrays.copyOfRange(groups, 0, bestStart));
        String tail = String.join(":", java.util.Arrays.copyOfRange(groups, bestStart + bestLength, 8));
        return head + "::" + tail;
    }

    static String tcpState(int state) {
        return switch (state) {
            case 1 -> "Closed";
            case 2 -> NetConnection.LISTENING;
            case 3 -> "Connecting";
            case 4 -> "Accepting";
            case 5 -> "Established";
            case 6, 7 -> "Closing";
            case 8 -> "Close wait";
            case 9, 10 -> "Closing";
            case 11 -> "Time wait";
            case 12 -> "Deleting";
            default -> "Unknown";
        };
    }
}
