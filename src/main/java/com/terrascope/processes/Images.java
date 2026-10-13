package com.terrascope.processes;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_CHAR_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT_UNALIGNED;

/**
 * A process's executable: its full path ({@code QueryFullProcessImageNameW}, which needs only the
 * limited query right) and what its version resource says (description, company, product,
 * version). Version resources are cached per path. Not thread-safe: one sampler thread uses it.
 */
final class Images {

    private static final int MAX_CACHED = 2_000;

    private final WinApi api;
    private final Map<String, RawSample.Image> byPath = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, RawSample.Image> eldest) {
            return size() > MAX_CACHED;
        }
    };

    Images(WinApi api) {
        this.api = api;
    }

    /** {@link RawSample.Image#UNKNOWN} when Windows will not open the process (protected, other session). */
    RawSample.Image of(long pid) {
        String path = path(pid);
        if (path.isEmpty()) {
            return RawSample.Image.UNKNOWN;
        }
        return byPath.computeIfAbsent(path.toLowerCase(Locale.ROOT), key -> describe(path));
    }

    private String path(long pid) {
        if (pid <= 4) {
            return "";
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment handle = (MemorySegment) api.openProcess.invokeExact(WinApi.PROCESS_QUERY_LIMITED_INFORMATION, 0,
                    (int) pid);
            if (handle.equals(MemorySegment.NULL)) {
                return "";
            }
            try {
                MemorySegment buffer = arena.allocate(32_768 * 2L, 2);
                MemorySegment size = arena.allocate(JAVA_INT);
                size.set(JAVA_INT, 0, 32_768);
                int ok = (int) api.queryFullProcessImageName.invokeExact(handle, 0, buffer, size);
                if (ok == 0) {
                    return "";
                }
                int length = size.get(JAVA_INT, 0);
                char[] chars = new char[length];
                for (int i = 0; i < length; i++) {
                    chars[i] = buffer.get(JAVA_CHAR_UNALIGNED, i * 2L);
                }
                return new String(chars);
            } finally {
                int ignored = (int) api.closeHandle.invokeExact(handle);
            }
        } catch (Throwable e) {
            return "";
        }
    }

    /** The version resource's strings in the file's own language, falling back to US English. */
    RawSample.Image describe(String path) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment widePath = WinApi.wide(arena, path);
            int size = (int) api.getFileVersionInfoSize.invokeExact(widePath, MemorySegment.NULL);
            if (size <= 0) {
                return new RawSample.Image(path, "", "", "", "");
            }
            MemorySegment block = arena.allocate(size, 8);
            int ok = (int) api.getFileVersionInfo.invokeExact(widePath, 0, size, block);
            if (ok == 0) {
                return new RawSample.Image(path, "", "", "", "");
            }
            for (String language : languages(arena, block)) {
                String description = value(arena, block, language, "FileDescription");
                String company = value(arena, block, language, "CompanyName");
                String product = value(arena, block, language, "ProductName");
                String version = value(arena, block, language, "FileVersion");
                if (!description.isEmpty() || !company.isEmpty() || !product.isEmpty() || !version.isEmpty()) {
                    return new RawSample.Image(path, description, company, product, version);
                }
            }
            return new RawSample.Image(path, "", "", "", "");
        } catch (Throwable e) {
            return new RawSample.Image(path, "", "", "", "");
        }
    }

    private List<String> languages(Arena arena, MemorySegment block) throws Throwable {
        MemorySegment pointer = arena.allocate(ADDRESS);
        MemorySegment length = arena.allocate(JAVA_INT);
        int ok = (int) api.verQueryValue.invokeExact(block, WinApi.wide(arena, "\\VarFileInfo\\Translation"), pointer, length);
        if (ok != 0 && length.get(JAVA_INT, 0) >= 4) {
            MemorySegment translation = pointer.get(ADDRESS, 0).reinterpret(4);
            int language = Short.toUnsignedInt(translation.get(JAVA_SHORT_UNALIGNED, 0));
            int codePage = Short.toUnsignedInt(translation.get(JAVA_SHORT_UNALIGNED, 2));
            return List.of(String.format(Locale.ROOT, "%04x%04x", language, codePage), "040904b0", "040904e4");
        }
        return List.of("040904b0", "040904e4");
    }

    private String value(Arena arena, MemorySegment block, String language, String name) throws Throwable {
        MemorySegment pointer = arena.allocate(ADDRESS);
        MemorySegment length = arena.allocate(JAVA_INT);
        String key = "\\StringFileInfo\\" + language + "\\" + name;
        int ok = (int) api.verQueryValue.invokeExact(block, WinApi.wide(arena, key), pointer, length);
        if (ok == 0 || length.get(JAVA_INT, 0) <= 1) {
            return "";
        }
        return WinApi.readWide(pointer.get(ADDRESS, 0)).strip();
    }
}
