package com.terrascope.model.system;

/**
 * How full one volume is.
 *
 * @param name       the drive, e.g. "C:"
 * @param label      the volume's name, e.g. "Windows"; empty when it has none
 * @param fileSystem e.g. "NTFS"; empty when unknown
 * @param totalBytes size in bytes
 * @param freeBytes  free space in bytes
 */
public record DiskUsage(String name, String label, String fileSystem, long totalBytes, long freeBytes) {

    public DiskUsage {
        name = name == null ? "" : name;
        label = label == null ? "" : label;
        fileSystem = fileSystem == null ? "" : fileSystem;
        totalBytes = Math.max(0, totalBytes);
        freeBytes = Math.clamp(freeBytes, 0, totalBytes);
    }

    public long usedBytes() {
        return totalBytes - freeBytes;
    }

    /** 0..1; 0 for a volume of size 0. */
    public double usedFraction() {
        return totalBytes == 0 ? 0 : (double) usedBytes() / totalBytes;
    }

    /** "C: Windows" or "C:". */
    public String displayName() {
        return label.isEmpty() ? name : name + " " + label;
    }
}
