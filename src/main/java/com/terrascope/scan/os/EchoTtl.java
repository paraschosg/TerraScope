package com.terrascope.scan.os;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Locale;
import java.util.OptionalInt;

/**
 * Reads the TTL of a ping reply, which {@code java.net} does not expose, by calling
 * {@code IcmpSendEcho} of Windows' {@code iphlpapi.dll}. Needs no administrator rights. IPv4
 * only. The JVM must run with {@code --enable-native-access}; where the call cannot be made the
 * answer is empty and the operating-system guess goes without this signal.
 *
 * <p>A call blocks in native code for up to the timeout and cannot be interrupted, so callers
 * run it on a platform thread.
 */
public final class EchoTtl {

    private static final Logger LOG = System.getLogger(EchoTtl.class.getName());

    private static final int PAYLOAD_BYTES = 32;
    /** {@code sizeof(ICMP_ECHO_REPLY)} on 64-bit Windows. */
    private static final int REPLY_STRUCT_BYTES = 40;
    private static final int REPLY_BUFFER_BYTES = REPLY_STRUCT_BYTES + PAYLOAD_BYTES + 8;
    private static final long STATUS_OFFSET = 4;
    private static final long TTL_OFFSET = 24;

    private record Functions(MethodHandle createFile, MethodHandle sendEcho, MethodHandle closeHandle) {
    }

    private static final Functions FUNCTIONS = link();

    private EchoTtl() {
    }

    private static Functions link() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
        boolean sixtyFourBit = ValueLayout.ADDRESS.byteSize() == 8;
        if (!windows || !sixtyFourBit) {
            return null;
        }
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup library = SymbolLookup.libraryLookup("iphlpapi.dll", Arena.global());
            return new Functions(
                    linker.downcallHandle(library.find("IcmpCreateFile").orElseThrow(),
                            FunctionDescriptor.of(ValueLayout.ADDRESS)),
                    linker.downcallHandle(library.find("IcmpSendEcho").orElseThrow(),
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                                    ValueLayout.ADDRESS, ValueLayout.JAVA_SHORT, ValueLayout.ADDRESS,
                                    ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)),
                    linker.downcallHandle(library.find("IcmpCloseHandle").orElseThrow(),
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));
        } catch (RuntimeException | LinkageError e) {
            LOG.log(Level.INFO, "Ping replies cannot be inspected; operating-system guesses go without the TTL", e);
            return null;
        }
    }

    /** The TTL of the reply to one echo request; empty when nobody answered or it cannot be read. */
    public static OptionalInt of(InetAddress address, int timeoutMillis) {
        if (FUNCTIONS == null || !(address instanceof Inet4Address)) {
            return OptionalInt.empty();
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment handle = (MemorySegment) FUNCTIONS.createFile().invokeExact();
            if (handle.address() == 0L || handle.address() == -1L) {
                return OptionalInt.empty();
            }
            try {
                MemorySegment destination = arena.allocate(4);
                destination.copyFrom(MemorySegment.ofArray(address.getAddress()));
                MemorySegment payload = arena.allocate(PAYLOAD_BYTES);
                MemorySegment reply = arena.allocate(REPLY_BUFFER_BYTES, 8);
                int replies = (int) FUNCTIONS.sendEcho().invokeExact(handle,
                        destination.get(ValueLayout.JAVA_INT_UNALIGNED, 0), payload, (short) PAYLOAD_BYTES,
                        MemorySegment.NULL, reply, REPLY_BUFFER_BYTES, timeoutMillis);
                boolean answered = replies > 0 && reply.get(ValueLayout.JAVA_INT, STATUS_OFFSET) == 0;
                int ttl = reply.get(ValueLayout.JAVA_BYTE, TTL_OFFSET) & 0xFF;
                return answered && ttl > 0 ? OptionalInt.of(ttl) : OptionalInt.empty();
            } finally {
                int closed = (int) FUNCTIONS.closeHandle().invokeExact(handle);
                if (closed == 0) {
                    LOG.log(Level.DEBUG, "An ICMP handle did not close");
                }
            }
        } catch (Throwable e) {
            LOG.log(Level.DEBUG, "Ping reply of " + address.getHostAddress() + " cannot be inspected", e);
            return OptionalInt.empty();
        }
    }
}
