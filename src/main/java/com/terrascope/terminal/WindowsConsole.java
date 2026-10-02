package com.terrascope.terminal;

import java.lang.System.Logger.Level;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Makes Ctrl+C work in the shells this process starts.
 *
 * <p>Windows keeps an "ignore Ctrl+C" flag per process and child processes inherit it. A JVM
 * started by a launcher that uses {@code CREATE_NEW_PROCESS_GROUP} (IDEs, build tools, some exe
 * wrappers) has the flag set, and every shell it spawns then ignores Ctrl+C: a running command
 * cannot be interrupted. {@code SetConsoleCtrlHandler(NULL, FALSE)} clears the flag for this
 * process. Called through the foreign function API, which needs
 * {@code --enable-native-access=ALL-UNNAMED}.
 */
final class WindowsConsole {

    private static boolean cleared;

    private WindowsConsole() {
    }

    /**
     * Clears the flag once per process. Thread-safe.
     *
     * @return false when the call could not be made or Windows refused it; shells still start,
     *         but Ctrl+C may not interrupt what runs in them
     */
    static synchronized boolean letChildrenReceiveCtrlC() {
        if (!cleared) {
            cleared = clearIgnoreFlag();
        }
        return cleared;
    }

    private static boolean clearIgnoreFlag() {
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            MethodHandle setConsoleCtrlHandler = linker.downcallHandle(
                    kernel32.find("SetConsoleCtrlHandler").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            int succeeded = (int) setConsoleCtrlHandler.invokeExact(MemorySegment.NULL, 0);
            return succeeded != 0;
        } catch (Throwable e) {
            System.getLogger(WindowsConsole.class.getName())
                    .log(Level.WARNING, "Ctrl+C could not be enabled for shells", e);
            return false;
        }
    }
}
