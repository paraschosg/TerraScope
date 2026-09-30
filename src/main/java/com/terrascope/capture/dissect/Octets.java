package com.terrascope.capture.dissect;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The captured bytes of one packet, read in network byte order. Every read is total: a read that
 * reaches past the captured bytes returns zero (or a shorter text) instead of throwing, so that a
 * decoder cannot fail on a truncated or hostile packet. Decoders decide with {@link #has} whether
 * a value is really there.
 */
public final class Octets {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final byte[] data;
    private final int limit;

    /**
     * @param data  the captured bytes; not copied, must not change while this object is used
     * @param limit number of valid bytes at the start of {@code data}
     */
    public Octets(byte[] data, int limit) {
        this.data = data;
        this.limit = Math.clamp(limit, 0, data.length);
    }

    public int limit() {
        return limit;
    }

    /** The same bytes, readable only up to {@code end}: a message cannot read past its own end. */
    public Octets upTo(int end) {
        return new Octets(data, Math.min(end, limit));
    }

    /** True when {@code count} bytes starting at {@code offset} were captured. */
    public boolean has(int offset, int count) {
        return offset >= 0 && count >= 0 && offset <= limit - count;
    }

    /** Bytes captured from {@code offset} on, at most {@code wanted}; never negative. */
    public int available(int offset, int wanted) {
        if (offset < 0 || offset >= limit || wanted <= 0) {
            return 0;
        }
        return Math.min(wanted, limit - offset);
    }

    public int u8(int offset) {
        return has(offset, 1) ? data[offset] & 0xff : 0;
    }

    public int u16(int offset) {
        return has(offset, 2) ? (data[offset] & 0xff) << 8 | data[offset + 1] & 0xff : 0;
    }

    public int u24(int offset) {
        return has(offset, 3)
                ? (data[offset] & 0xff) << 16 | (data[offset + 1] & 0xff) << 8 | data[offset + 2] & 0xff
                : 0;
    }

    /** Four bytes as a signed int; use {@link #u32} for the unsigned value. */
    public int i32(int offset) {
        return has(offset, 4)
                ? (data[offset] & 0xff) << 24 | (data[offset + 1] & 0xff) << 16
                        | (data[offset + 2] & 0xff) << 8 | data[offset + 3] & 0xff
                : 0;
    }

    public long u32(int offset) {
        return i32(offset) & 0xffff_ffffL;
    }

    /** Four bytes in little-endian order, as used by the loopback link header on Windows. */
    public long u32LittleEndian(int offset) {
        return Integer.reverseBytes(i32(offset)) & 0xffff_ffffL;
    }

    public long u48(int offset) {
        return has(offset, 6) ? (long) u16(offset) << 32 | u32(offset + 2) : 0;
    }

    public long i64(int offset) {
        return has(offset, 8) ? u32(offset) << 32 | u32(offset + 4) : 0;
    }

    /** The bytes as text, unprintable ones shown as a dot; shorter when the packet ends early. */
    public String ascii(int offset, int count) {
        int present = available(offset, count);
        StringBuilder text = new StringBuilder(present);
        for (int i = 0; i < present; i++) {
            int value = data[offset + i] & 0xff;
            text.append(value >= 0x20 && value < 0x7f ? (char) value : '.');
        }
        return text.toString();
    }

    /** The bytes decoded as UTF-8, for names that may carry non-ASCII characters. */
    public String utf8(int offset, int count) {
        int present = available(offset, count);
        String text = new String(data, present == 0 ? 0 : offset, present, StandardCharsets.UTF_8);
        StringBuilder clean = new StringBuilder(text.length());
        text.codePoints().forEach(point ->
                clean.appendCodePoint(Character.isISOControl(point) || point == 0xfffd ? '.' : point));
        return clean.toString();
    }

    /** Lower-case hexadecimal without separators; shorter when the packet ends early. */
    public String hex(int offset, int count) {
        int present = available(offset, count);
        char[] text = new char[present * 2];
        for (int i = 0; i < present; i++) {
            int value = data[offset + i] & 0xff;
            text[2 * i] = HEX[value >>> 4];
            text[2 * i + 1] = HEX[value & 0x0f];
        }
        return new String(text);
    }

    /** A copy of the bytes; shorter when the packet ends early. */
    public byte[] copy(int offset, int count) {
        int present = available(offset, count);
        return present == 0 ? new byte[0] : Arrays.copyOfRange(data, offset, offset + present);
    }

    /** Position of the first {@code value} in {@code [from, to)}, or -1. */
    public int indexOf(int value, int from, int to) {
        int end = Math.min(to, limit);
        for (int i = Math.max(from, 0); i < end; i++) {
            if ((data[i] & 0xff) == value) {
                return i;
            }
        }
        return -1;
    }

    /** True when the bytes at {@code offset} are exactly the ASCII characters of {@code text}. */
    public boolean startsWith(int offset, String text) {
        if (!has(offset, text.length())) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if ((data[offset + i] & 0xff) != text.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
