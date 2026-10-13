package com.terrascope.system;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.time.Duration;
import java.util.Optional;

/** Time since Windows started, from {@code GetTickCount64} in kernel32 (FFM). */
final class Uptime {

    private static final MethodHandle TICKS = lookup();

    private Uptime() {
    }

    /** Empty when kernel32 cannot be reached (not Windows, native access denied). */
    static Optional<Duration> now() {
        if (TICKS == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Duration.ofMillis((long) TICKS.invokeExact()));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    private static MethodHandle lookup() {
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            return kernel32.find("GetTickCount64")
                    .map(symbol -> linker.downcallHandle(symbol, FunctionDescriptor.of(ValueLayout.JAVA_LONG)))
                    .orElse(null);
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            return null;
        }
    }
}
