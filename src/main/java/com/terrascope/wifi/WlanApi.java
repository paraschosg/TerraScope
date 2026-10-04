package com.terrascope.wifi;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/**
 * The few functions of the Windows Native Wifi API ({@code wlanapi.dll}) the survey needs, bound
 * through the foreign function API, with the layouts of the structures they return (x64). Every
 * call reads only; {@link #scan} asks the adapter to refresh its own list of networks.
 *
 * <p>Load with {@link #load()}; when the DLL is missing (Windows without WLAN support) it throws
 * {@link UnsatisfiedLinkError}. Thread-safe: the handles are stateless.
 */
final class WlanApi {

    static final int ERROR_SUCCESS = 0;
    static final int ERROR_ACCESS_DENIED = 5;
    static final int ERROR_NOT_SUPPORTED = 50;
    static final int ERROR_SERVICE_NOT_ACTIVE = 1062;
    static final int ERROR_NOT_FOUND = 1168;
    static final int ERROR_INVALID_STATE = 5023;
    static final int ERROR_NDIS_DOT11_POWER_STATE_INVALID = 0x80342002;

    static final int INTERFACE_INFO_SIZE = 532;
    static final int BSS_ENTRY_SIZE = 360;
    static final int AVAILABLE_NETWORK_SIZE = 628;

    static final int STATE_CONNECTED = 1;
    static final int OPCODE_RADIO_STATE = 4;
    static final int OPCODE_CURRENT_CONNECTION = 7;
    static final int NOTIFICATION_SOURCE_NONE = 0;
    static final int NOTIFICATION_SOURCE_ACM = 0x08;
    static final int ACM_SCAN_COMPLETE = 7;
    static final int ACM_SCAN_FAIL = 8;
    static final int ACM_SCAN_LIST_REFRESH = 26;
    static final int AVAILABLE_NETWORK_CONNECTED = 0x1;

    private static final Linker LINKER = Linker.nativeLinker();
    /** Scan listeners by interface GUID; the one upcall stub dispatches to them. */
    private static final Map<String, IntConsumer> LISTENERS = new ConcurrentHashMap<>();
    private static volatile WlanApi loaded;

    private final MethodHandle openHandle;
    private final MethodHandle closeHandle;
    private final MethodHandle enumInterfaces;
    private final MethodHandle scan;
    private final MethodHandle getBssList;
    private final MethodHandle getAvailableList;
    private final MethodHandle queryInterface;
    private final MethodHandle registerNotification;
    private final MethodHandle freeMemory;
    private final MethodHandle guidToLuid;
    private final MethodHandle luidToAlias;
    private final MemorySegment callback;

    private WlanApi() {
        SymbolLookup wlan = SymbolLookup.libraryLookup("wlanapi.dll", Arena.global());
        openHandle = bind(wlan, "WlanOpenHandle", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        closeHandle = bind(wlan, "WlanCloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        enumInterfaces = bind(wlan, "WlanEnumInterfaces", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        scan = bind(wlan, "WlanScan", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        getBssList = bind(wlan, "WlanGetNetworkBssList",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
        getAvailableList = bind(wlan, "WlanGetAvailableNetworkList",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
        queryInterface = bind(wlan, "WlanQueryInterface",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        registerNotification = bind(wlan, "WlanRegisterNotification",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        freeMemory = bind(wlan, "WlanFreeMemory", FunctionDescriptor.ofVoid(ADDRESS));
        SymbolLookup iphlp = SymbolLookup.libraryLookup("iphlpapi.dll", Arena.global());
        guidToLuid = bind(iphlp, "ConvertInterfaceGuidToLuid", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        luidToAlias = bind(iphlp, "ConvertInterfaceLuidToAlias",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_LONG));
        try {
            MethodHandle target = MethodHandles.lookup().findStatic(WlanApi.class, "notified",
                    MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class));
            callback = LINKER.upcallStub(target, FunctionDescriptor.ofVoid(ADDRESS, ADDRESS), Arena.global());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The API, loaded once.
     *
     * @throws UnsatisfiedLinkError when wlanapi.dll is not on this computer
     */
    static WlanApi load() {
        WlanApi api = loaded;
        if (api == null) {
            synchronized (WlanApi.class) {
                api = loaded;
                if (api == null) {
                    try {
                        api = new WlanApi();
                    } catch (IllegalArgumentException missing) {
                        UnsatisfiedLinkError error = new UnsatisfiedLinkError("wlanapi.dll: " + missing.getMessage());
                        error.initCause(missing);
                        throw error;
                    }
                    loaded = api;
                }
            }
        }
        return api;
    }

    // Calls -------------------------------------------------------------------------------------

    /** WlanOpenHandle, client version 2; returns the error code, the handle in {@code out[0]}. */
    int open(Arena arena, MemorySegment[] out) {
        MemorySegment negotiated = arena.allocate(JAVA_INT);
        MemorySegment handle = arena.allocate(ADDRESS);
        int result = (int) invoke(openHandle, 2, MemorySegment.NULL, negotiated, handle);
        out[0] = handle.get(ADDRESS, 0);
        return result;
    }

    void close(MemorySegment handle) {
        invoke(closeHandle, handle, MemorySegment.NULL);
    }

    void free(MemorySegment memory) {
        if (!memory.equals(MemorySegment.NULL)) {
            invoke(freeMemory, memory);
        }
    }

    /** WlanEnumInterfaces: the list's address in {@code out[0]}. */
    int interfaces(Arena arena, MemorySegment handle, MemorySegment[] out) {
        MemorySegment list = arena.allocate(ADDRESS);
        int result = (int) invoke(enumInterfaces, handle, MemorySegment.NULL, list);
        out[0] = list.get(ADDRESS, 0);
        return result;
    }

    int scan(MemorySegment handle, MemorySegment guid) {
        return (int) invoke(scan, handle, guid, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL);
    }

    /** WlanGetNetworkBssList for every network (any BSS type): the list in {@code out[0]}. */
    int bssList(Arena arena, MemorySegment handle, MemorySegment guid, MemorySegment[] out) {
        MemorySegment list = arena.allocate(ADDRESS);
        int result = (int) invoke(getBssList, handle, guid, MemorySegment.NULL, 3, 0, MemorySegment.NULL, list);
        out[0] = list.get(ADDRESS, 0);
        return result;
    }

    int availableList(Arena arena, MemorySegment handle, MemorySegment guid, MemorySegment[] out) {
        MemorySegment list = arena.allocate(ADDRESS);
        int result = (int) invoke(getAvailableList, handle, guid, 0, MemorySegment.NULL, list);
        out[0] = list.get(ADDRESS, 0);
        return result;
    }

    /** WlanQueryInterface: data in {@code out[0]}, its size in {@code size[0]}. */
    int query(Arena arena, MemorySegment handle, MemorySegment guid, int opcode, MemorySegment[] out, int[] size) {
        MemorySegment length = arena.allocate(JAVA_INT);
        MemorySegment data = arena.allocate(ADDRESS);
        int result = (int) invoke(queryInterface, handle, guid, opcode, MemorySegment.NULL, length, data,
                MemorySegment.NULL);
        out[0] = data.get(ADDRESS, 0);
        size[0] = length.get(JAVA_INT, 0);
        return result;
    }

    /** Routes ACM scan notifications of the handle to {@link #listen}ers; or stops when {@code on} is false. */
    int notifications(Arena arena, MemorySegment handle, boolean on) {
        MemorySegment previous = arena.allocate(JAVA_INT);
        return (int) invoke(registerNotification, handle, on ? NOTIFICATION_SOURCE_ACM : NOTIFICATION_SOURCE_NONE,
                1, on ? callback : MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, previous);
    }

    /** {@code listener} receives the ACM notification codes for this interface until {@link #unlisten}. */
    static void listen(String guid, IntConsumer listener) {
        LISTENERS.put(guid, listener);
    }

    static void unlisten(String guid) {
        LISTENERS.remove(guid);
    }

    /** The interface alias ("Wi-Fi") of an interface GUID; empty when unknown. */
    String alias(Arena arena, MemorySegment guid) {
        try {
            MemorySegment luid = arena.allocate(JAVA_LONG);
            if ((int) guidToLuid.invokeExact(guid, luid) != 0) {
                return "";
            }
            MemorySegment alias = arena.allocate(257 * 2L);
            if ((int) luidToAlias.invokeExact(luid, alias, 257L) != 0) {
                return "";
            }
            return wide(alias, 0, 257);
        } catch (Throwable e) {
            return "";
        }
    }

    // Layouts -----------------------------------------------------------------------------------

    /** A UTF-16 string of at most {@code chars} characters ending at its first NUL. */
    static String wide(MemorySegment memory, long offset, int chars) {
        byte[] bytes = memory.asSlice(offset, chars * 2L).toArray(JAVA_BYTE);
        int length = 0;
        while (length + 1 < bytes.length && (bytes[length] != 0 || bytes[length + 1] != 0)) {
            length += 2;
        }
        return new String(bytes, 0, length, StandardCharsets.UTF_16LE);
    }

    /** "{xxxxxxxx-xxxx-...}" of 16 GUID bytes. */
    static String guidText(MemorySegment guid) {
        int a = guid.get(ValueLayout.JAVA_INT_UNALIGNED, 0);
        int b = guid.get(ValueLayout.JAVA_SHORT_UNALIGNED, 4) & 0xFFFF;
        int c = guid.get(ValueLayout.JAVA_SHORT_UNALIGNED, 6) & 0xFFFF;
        StringBuilder text = new StringBuilder(String.format("%08x-%04x-%04x-", a, b, c));
        for (int i = 8; i < 16; i++) {
            if (i == 10) {
                text.append('-');
            }
            text.append(String.format("%02x", guid.get(JAVA_BYTE, i) & 0xFF));
        }
        return text.toString();
    }

    static int u16(MemorySegment memory, long offset) {
        return memory.get(JAVA_SHORT, offset) & 0xFFFF;
    }

    // Upcall ------------------------------------------------------------------------------------

    /** WLAN_NOTIFICATION_CALLBACK: must never throw. */
    private static void notified(MemorySegment data, MemorySegment context) {
        try {
            MemorySegment notification = data.reinterpret(40);
            int source = notification.get(JAVA_INT, 0);
            int code = notification.get(JAVA_INT, 4);
            if (source != NOTIFICATION_SOURCE_ACM) {
                return;
            }
            IntConsumer listener = LISTENERS.get(guidText(notification.asSlice(8, 16)));
            if (listener != null) {
                listener.accept(code);
            }
        } catch (Throwable ignored) {
            // an exception here would end the process
        }
    }

    private static MethodHandle bind(SymbolLookup library, String name, FunctionDescriptor descriptor) {
        MemorySegment symbol = library.find(name)
                .orElseThrow(() -> new IllegalArgumentException(name + " is missing"));
        return LINKER.downcallHandle(symbol, descriptor);
    }

    private static Object invoke(MethodHandle handle, Object... arguments) {
        try {
            return handle.invokeWithArguments(arguments);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
