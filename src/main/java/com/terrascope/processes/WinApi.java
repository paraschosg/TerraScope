package com.terrascope.processes;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * The Windows functions process monitoring needs, bound through FFM. Every function only reads,
 * except {@code OpenProcess}/{@code CloseHandle} which open and close query handles.
 * {@link #load()} throws when a library or function is missing.
 */
final class WinApi {

    static final int SYSTEM_PROCESS_INFORMATION = 5;
    static final int SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION = 8;
    static final int STATUS_INFO_LENGTH_MISMATCH = 0xC0000004;
    static final int PROCESS_QUERY_LIMITED_INFORMATION = 0x1000;
    static final int ERROR_INSUFFICIENT_BUFFER = 122;
    static final int AF_INET = 2;
    static final int AF_INET6 = 23;
    static final int TCP_TABLE_OWNER_PID_ALL = 5;
    static final int UDP_TABLE_OWNER_PID = 1;
    static final int PDH_FMT_DOUBLE = 0x00000200;
    static final int PDH_MORE_DATA = 0x800007D2;

    final MethodHandle ntQuerySystemInformation;
    final MethodHandle getSystemTimes;
    final MethodHandle getPerformanceInfo;
    final MethodHandle getTickCount64;
    final MethodHandle openProcess;
    final MethodHandle closeHandle;
    final MethodHandle queryFullProcessImageName;
    final MethodHandle getExtendedTcpTable;
    final MethodHandle getExtendedUdpTable;
    final MethodHandle getFileVersionInfoSize;
    final MethodHandle getFileVersionInfo;
    final MethodHandle verQueryValue;
    final MethodHandle pdhOpenQuery;
    final MethodHandle pdhAddEnglishCounter;
    final MethodHandle pdhCollectQueryData;
    final MethodHandle pdhGetFormattedCounterArray;
    final MethodHandle pdhCloseQuery;

    private WinApi() {
        Linker linker = Linker.nativeLinker();
        Arena global = Arena.global();
        SymbolLookup ntdll = SymbolLookup.libraryLookup("ntdll", global);
        SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", global);
        SymbolLookup iphlpapi = SymbolLookup.libraryLookup("iphlpapi", global);
        SymbolLookup version = SymbolLookup.libraryLookup("version", global);
        SymbolLookup pdh = SymbolLookup.libraryLookup("pdh", global);
        ntQuerySystemInformation = bind(linker, ntdll, "NtQuerySystemInformation",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        getSystemTimes = bind(linker, kernel32, "GetSystemTimes",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        getPerformanceInfo = bind(linker, kernel32, "K32GetPerformanceInfo",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        getTickCount64 = bind(linker, kernel32, "GetTickCount64", FunctionDescriptor.of(JAVA_LONG));
        openProcess = bind(linker, kernel32, "OpenProcess",
                FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
        closeHandle = bind(linker, kernel32, "CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        queryFullProcessImageName = bind(linker, kernel32, "QueryFullProcessImageNameW",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
        getExtendedTcpTable = bind(linker, iphlpapi, "GetExtendedTcpTable",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
        getExtendedUdpTable = bind(linker, iphlpapi, "GetExtendedUdpTable",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
        getFileVersionInfoSize = bind(linker, version, "GetFileVersionInfoSizeW",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        getFileVersionInfo = bind(linker, version, "GetFileVersionInfoW",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        verQueryValue = bind(linker, version, "VerQueryValueW",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        pdhOpenQuery = bind(linker, pdh, "PdhOpenQueryW",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS));
        pdhAddEnglishCounter = bind(linker, pdh, "PdhAddEnglishCounterW",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS));
        pdhCollectQueryData = bind(linker, pdh, "PdhCollectQueryData", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        pdhGetFormattedCounterArray = bind(linker, pdh, "PdhGetFormattedCounterArrayW",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        pdhCloseQuery = bind(linker, pdh, "PdhCloseQuery", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    }

    /** @throws IllegalArgumentException or UnsatisfiedLinkError when something is missing (not Windows) */
    static WinApi load() {
        return new WinApi();
    }

    private static MethodHandle bind(Linker linker, SymbolLookup library, String name, FunctionDescriptor descriptor) {
        MemorySegment symbol = library.find(name)
                .orElseThrow(() -> new UnsatisfiedLinkError(name + " is not available"));
        return linker.downcallHandle(symbol, descriptor);
    }

    /** A NUL-terminated UTF-16 string. */
    static MemorySegment wide(Arena arena, String text) {
        return arena.allocateFrom(text, java.nio.charset.StandardCharsets.UTF_16LE);
    }

    /** Reads a NUL-terminated UTF-16 string at {@code address}. */
    static String readWide(MemorySegment address) {
        if (address.equals(MemorySegment.NULL)) {
            return "";
        }
        MemorySegment unbounded = address.reinterpret(Long.MAX_VALUE);
        long length = 0;
        while (unbounded.get(ValueLayout.JAVA_CHAR_UNALIGNED, length * 2) != 0 && length < 32_768) {
            length++;
        }
        char[] chars = new char[(int) length];
        for (int i = 0; i < length; i++) {
            chars[i] = unbounded.get(ValueLayout.JAVA_CHAR_UNALIGNED, (long) i * 2);
        }
        return new String(chars);
    }
}
