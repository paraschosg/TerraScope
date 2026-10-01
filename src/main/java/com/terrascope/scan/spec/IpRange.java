package com.terrascope.scan.spec;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** An inclusive range of IPv4 addresses. */
public record IpRange(long start, long end) {

    public IpRange {
        if (start < 0 || end > Ipv4.MAX || start > end) {
            throw new IllegalArgumentException("Not a range: " + start + ".." + end);
        }
    }

    public static IpRange of(String first, String last) {
        return new IpRange(Ipv4.parse(first), Ipv4.parse(last));
    }

    public static IpRange single(long address) {
        return new IpRange(address, address);
    }

    public long size() {
        return end - start + 1;
    }

    public boolean contains(long address) {
        return address >= start && address <= end;
    }

    /** The smallest list of CIDR blocks that covers exactly this range. */
    public List<String> toCidrs() {
        List<String> blocks = new ArrayList<>();
        long next = start;
        while (next <= end) {
            int alignedBits = next == 0 ? 32 : Math.min(32, Long.numberOfTrailingZeros(next));
            int fittingBits = 63 - Long.numberOfLeadingZeros(end - next + 1);
            int bits = Math.min(alignedBits, fittingBits);
            blocks.add(Ipv4.format(next) + "/" + (32 - bits));
            next += 1L << bits;
        }
        return blocks;
    }

    /** One address, one CIDR block when the range is exactly one, else "first-last". */
    public String describe() {
        if (start == end) {
            return Ipv4.format(start);
        }
        List<String> blocks = toCidrs();
        return blocks.size() == 1 ? blocks.getFirst() : toString();
    }

    @Override
    public String toString() {
        return start == end ? Ipv4.format(start) : Ipv4.format(start) + "-" + Ipv4.format(end);
    }

    /** Sorted, with overlapping and adjacent ranges joined. */
    public static List<IpRange> merge(List<IpRange> ranges) {
        List<IpRange> sorted = new ArrayList<>(ranges);
        sorted.sort(Comparator.comparingLong(IpRange::start));
        List<IpRange> merged = new ArrayList<>();
        for (IpRange range : sorted) {
            if (!merged.isEmpty() && range.start() <= merged.getLast().end() + 1) {
                IpRange last = merged.removeLast();
                merged.add(new IpRange(last.start(), Math.max(last.end(), range.end())));
            } else {
                merged.add(range);
            }
        }
        return merged;
    }

    /** {@code from} without {@code removed}. Both lists must be merged. */
    public static List<IpRange> subtract(List<IpRange> from, List<IpRange> removed) {
        if (removed.isEmpty()) {
            return from;
        }
        List<IpRange> kept = new ArrayList<>();
        for (IpRange range : from) {
            long cursor = range.start();
            for (IpRange hole : removed) {
                if (hole.end() < cursor) {
                    continue;
                }
                if (hole.start() > range.end()) {
                    break;
                }
                if (hole.start() > cursor) {
                    kept.add(new IpRange(cursor, hole.start() - 1));
                }
                cursor = hole.end() + 1;
                if (cursor > range.end()) {
                    break;
                }
            }
            if (cursor <= range.end()) {
                kept.add(new IpRange(cursor, range.end()));
            }
        }
        return kept;
    }
}
