package com.terrascope.terminal;

import java.lang.System.Logger.Level;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Optional;

/**
 * A Windows job object holding a shell and every process the shell starts, directly or through
 * others, also those that leave the shell's console or whose parent has ended.
 *
 * <p>The job ends all of them when it is {@linkplain #terminate() terminated}, when it is
 * {@linkplain #close() closed}, and when this JVM ends in any way, also when it is killed: the
 * job is marked "kill on close" and only this JVM holds a handle to it. A program that
 * explicitly asks to leave the job when it starts a process may do so; that process is not
 * ended. Called through the foreign function API, which needs
 * {@code --enable-native-access=ALL-UNNAMED}. Thread-safe.
 */
final class ProcessJob implements AutoCloseable {

    private static final int JOB_OBJECT_EXTENDED_LIMIT_INFORMATION = 9;
    private static final long EXTENDED_LIMIT_INFORMATION_SIZE = 144;
    private static final long LIMIT_FLAGS_OFFSET = 16;
    private static final int LIMIT_BREAKAWAY_OK = 0x0800;
    private static final int LIMIT_KILL_ON_JOB_CLOSE = 0x2000;
    private static final int PROCESS_TERMINATE = 0x0001;
    private static final int PROCESS_SET_QUOTA = 0x0100;
    private static final int EXIT_CODE_WHEN_TERMINATED = 1;

    private MemorySegment job;

    private ProcessJob(MemorySegment job) {
        this.job = job;
    }

    /**
     * Puts a freshly started process into a new job. The processes it starts from then on belong
     * to the job too.
     *
     * @return empty when Windows refused or the call could not be made; the process runs on,
     *         outside of any job of this class
     */
    static Optional<ProcessJob> containing(long pid) {
        try {
            MemorySegment job = (MemorySegment) Kernel32.CREATE_JOB_OBJECT.invokeExact(MemorySegment.NULL,
                    MemorySegment.NULL);
            if (job.address() == 0) {
                refused("CreateJobObject", pid);
                return Optional.empty();
            }
            if (!killOnClose(job, pid) || !assign(job, pid)) {
                closeHandle(job);
                return Optional.empty();
            }
            return Optional.of(new ProcessJob(job));
        } catch (Throwable e) {
            System.getLogger(ProcessJob.class.getName())
                    .log(Level.WARNING, "Process " + pid + " could not be put into a job", e);
            return Optional.empty();
        }
    }

    /** Ends every process of the job now. Harmless after {@link #close()}. */
    synchronized void terminate() {
        if (job == null) {
            return;
        }
        try {
            int ignored = (int) Kernel32.TERMINATE_JOB_OBJECT.invokeExact(job, EXIT_CODE_WHEN_TERMINATED);
        } catch (Throwable e) {
            System.getLogger(ProcessJob.class.getName()).log(Level.WARNING, "A job could not be terminated", e);
        }
    }

    /** Releases the job, which ends every process still in it. Idempotent. */
    @Override
    public synchronized void close() {
        if (job != null) {
            closeHandle(job);
            job = null;
        }
    }

    private static boolean killOnClose(MemorySegment job, long pid) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment limits = arena.allocate(EXTENDED_LIMIT_INFORMATION_SIZE, 8);
            limits.set(ValueLayout.JAVA_INT, LIMIT_FLAGS_OFFSET, LIMIT_KILL_ON_JOB_CLOSE | LIMIT_BREAKAWAY_OK);
            int succeeded = (int) Kernel32.SET_INFORMATION_JOB_OBJECT.invokeExact(job,
                    JOB_OBJECT_EXTENDED_LIMIT_INFORMATION, limits, (int) EXTENDED_LIMIT_INFORMATION_SIZE);
            return succeeded != 0 || refused("SetInformationJobObject", pid);
        }
    }

    private static boolean assign(MemorySegment job, long pid) throws Throwable {
        MemorySegment process = (MemorySegment) Kernel32.OPEN_PROCESS.invokeExact(
                PROCESS_SET_QUOTA | PROCESS_TERMINATE, 0, (int) pid);
        if (process.address() == 0) {
            return refused("OpenProcess", pid);
        }
        try {
            int succeeded = (int) Kernel32.ASSIGN_PROCESS_TO_JOB_OBJECT.invokeExact(job, process);
            return succeeded != 0 || refused("AssignProcessToJobObject", pid);
        } finally {
            closeHandle(process);
        }
    }

    private static void closeHandle(MemorySegment handle) {
        try {
            int ignored = (int) Kernel32.CLOSE_HANDLE.invokeExact(handle);
        } catch (Throwable e) {
            System.getLogger(ProcessJob.class.getName()).log(Level.WARNING, "A handle could not be closed", e);
        }
    }

    /** Logs that Windows refused a call; always false. */
    private static boolean refused(String call, long pid) {
        System.getLogger(ProcessJob.class.getName()).log(Level.WARNING, "Windows refused " + call + " for process "
                + pid + "; the processes its shell starts are ended only while they are its descendants");
        return false;
    }

    /** The functions of kernel32.dll this class calls, looked up on first use. */
    private static final class Kernel32 {

        private static final Linker LINKER = Linker.nativeLinker();
        private static final SymbolLookup LIBRARY = SymbolLookup.libraryLookup("kernel32", Arena.global());

        static final MethodHandle CREATE_JOB_OBJECT = function("CreateJobObjectW",
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        static final MethodHandle SET_INFORMATION_JOB_OBJECT = function("SetInformationJobObject",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        static final MethodHandle OPEN_PROCESS = function("OpenProcess",
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT));
        static final MethodHandle ASSIGN_PROCESS_TO_JOB_OBJECT = function("AssignProcessToJobObject",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        static final MethodHandle TERMINATE_JOB_OBJECT = function("TerminateJobObject",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        static final MethodHandle CLOSE_HANDLE = function("CloseHandle",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));

        private static MethodHandle function(String name, FunctionDescriptor descriptor) {
            return LINKER.downcallHandle(LIBRARY.find(name).orElseThrow(), descriptor);
        }
    }
}
