package com.terrascope.demo;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A growing byte array written in network byte order. Not thread-safe. */
final class ByteSink {

    private byte[] bytes;
    private int size;

    ByteSink() {
        this(128);
    }

    ByteSink(int capacity) {
        this.bytes = new byte[Math.max(16, capacity)];
    }

    int size() {
        return size;
    }

    ByteSink u8(int value) {
        ensure(1);
        bytes[size++] = (byte) value;
        return this;
    }

    ByteSink u16(int value) {
        ensure(2);
        bytes[size++] = (byte) (value >> 8);
        bytes[size++] = (byte) value;
        return this;
    }

    ByteSink u24(int value) {
        ensure(3);
        bytes[size++] = (byte) (value >> 16);
        bytes[size++] = (byte) (value >> 8);
        bytes[size++] = (byte) value;
        return this;
    }

    ByteSink u32(long value) {
        ensure(4);
        bytes[size++] = (byte) (value >> 24);
        bytes[size++] = (byte) (value >> 16);
        bytes[size++] = (byte) (value >> 8);
        bytes[size++] = (byte) value;
        return this;
    }

    ByteSink u64(long value) {
        return u32(value >>> 32).u32(value);
    }

    ByteSink bytes(byte[] value) {
        ensure(value.length);
        System.arraycopy(value, 0, bytes, size, value.length);
        size += value.length;
        return this;
    }

    ByteSink bytes(byte[] value, int offset, int length) {
        ensure(length);
        System.arraycopy(value, offset, bytes, size, length);
        size += length;
        return this;
    }

    ByteSink ascii(String text) {
        return bytes(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    ByteSink zeros(int count) {
        ensure(count);
        size += count;
        return this;
    }

    /** Overwrites two bytes written earlier. */
    ByteSink putU16(int position, int value) {
        bytes[position] = (byte) (value >> 8);
        bytes[position + 1] = (byte) value;
        return this;
    }

    /** Overwrites three bytes written earlier. */
    ByteSink putU24(int position, int value) {
        bytes[position] = (byte) (value >> 16);
        bytes[position + 1] = (byte) (value >> 8);
        bytes[position + 2] = (byte) value;
        return this;
    }

    byte[] toArray() {
        return Arrays.copyOf(bytes, size);
    }

    private void ensure(int more) {
        if (size + more > bytes.length) {
            bytes = Arrays.copyOf(bytes, Math.max(bytes.length * 2, size + more));
        }
    }
}
