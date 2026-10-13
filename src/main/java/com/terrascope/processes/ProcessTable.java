package com.terrascope.processes;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.JAVA_CHAR_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_INT_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_LONG_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_SHORT_UNALIGNED;

/**
 * Reads the list {@code NtQuerySystemInformation(SystemProcessInformation)} fills: one
 * {@code SYSTEM_PROCESS_INFORMATION} per process, chained by {@code NextEntryOffset}. The offsets are
 * those of 64-bit Windows (Vista and later), the layout Task Manager itself reads.
 */
final class ProcessTable {

    static final int NEXT_ENTRY_OFFSET = 0;
    static final int NUMBER_OF_THREADS = 4;
    static final int WORKING_SET_PRIVATE = 8;
    static final int CREATE_TIME = 32;
    static final int USER_TIME = 40;
    static final int KERNEL_TIME = 48;
    static final int IMAGE_NAME_LENGTH = 56;
    static final int IMAGE_NAME_BUFFER = 64;
    static final int UNIQUE_PROCESS_ID = 80;
    static final int PARENT_PROCESS_ID = 88;
    static final int HANDLE_COUNT = 96;
    static final int SESSION_ID = 100;
    static final int WORKING_SET = 144;
    static final int PAGEFILE_USAGE = 184;
    static final int READ_TRANSFER = 232;
    static final int WRITE_TRANSFER = 240;
    static final int OTHER_TRANSFER = 248;
    /** The fixed part; thread entries follow it. */
    static final int ENTRY_SIZE = 256;

    private ProcessTable() {
    }

    /**
     * @param buffer what the call filled, sized to the returned length; image names point into it
     */
    static List<RawProcess> parse(MemorySegment buffer) {
        List<RawProcess> processes = new ArrayList<>();
        long offset = 0;
        long size = buffer.byteSize();
        while (offset + ENTRY_SIZE <= size) {
            long pid = buffer.get(JAVA_LONG_UNALIGNED, offset + UNIQUE_PROCESS_ID);
            String name = imageName(buffer, offset);
            if (pid == 0 && name.isEmpty()) {
                name = "System Idle Process";
            }
            processes.add(new RawProcess(pid,
                    buffer.get(JAVA_LONG_UNALIGNED, offset + PARENT_PROCESS_ID),
                    name,
                    buffer.get(JAVA_LONG_UNALIGNED, offset + CREATE_TIME),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + USER_TIME),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + KERNEL_TIME),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + WORKING_SET_PRIVATE),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + WORKING_SET),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + PAGEFILE_USAGE),
                    buffer.get(JAVA_INT_UNALIGNED, offset + NUMBER_OF_THREADS),
                    buffer.get(JAVA_INT_UNALIGNED, offset + HANDLE_COUNT),
                    buffer.get(JAVA_INT_UNALIGNED, offset + SESSION_ID),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + READ_TRANSFER),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + WRITE_TRANSFER),
                    buffer.get(JAVA_LONG_UNALIGNED, offset + OTHER_TRANSFER)));
            long next = Integer.toUnsignedLong(buffer.get(JAVA_INT_UNALIGNED, offset + NEXT_ENTRY_OFFSET));
            if (next == 0) {
                break;
            }
            offset += next;
        }
        return processes;
    }

    /** The UNICODE_STRING's characters; its buffer points into the same block. */
    private static String imageName(MemorySegment buffer, long entry) {
        int bytes = Short.toUnsignedInt(buffer.get(JAVA_SHORT_UNALIGNED, entry + IMAGE_NAME_LENGTH));
        long pointer = buffer.get(JAVA_LONG_UNALIGNED, entry + IMAGE_NAME_BUFFER);
        long at = pointer - buffer.address();
        if (bytes == 0 || pointer == 0 || at < 0 || at + bytes > buffer.byteSize()) {
            return "";
        }
        char[] chars = new char[bytes / 2];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = buffer.get(JAVA_CHAR_UNALIGNED, at + i * 2L);
        }
        return new String(chars);
    }
}
