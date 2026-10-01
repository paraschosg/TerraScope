package com.terrascope.capture.dissect;

import java.util.Arrays;

/**
 * The filterable values found while scanning one packet, in the order they appear. Filled by the
 * dissector on request and read by the display filter. Reused from packet to packet; not
 * thread-safe.
 */
public final class FieldValues {

    private FieldKey[] keys = new FieldKey[16];
    private long[] highs = new long[16];
    private long[] lows = new long[16];
    private String[] texts = new String[16];
    private int count;

    public void clear() {
        Arrays.fill(texts, 0, count, null);
        count = 0;
    }

    public void number(FieldKey key, long value) {
        add(key, 0, value, null);
    }

    public void flag(FieldKey key, boolean value) {
        add(key, 0, value ? 1 : 0, null);
    }

    public void address(FieldKey key, long high, long low) {
        add(key, high, low, null);
    }

    public void text(FieldKey key, String value) {
        add(key, 0, 0, value);
    }

    private void add(FieldKey key, long high, long low, String text) {
        if (count == keys.length) {
            int larger = count * 2;
            keys = Arrays.copyOf(keys, larger);
            highs = Arrays.copyOf(highs, larger);
            lows = Arrays.copyOf(lows, larger);
            texts = Arrays.copyOf(texts, larger);
        }
        keys[count] = key;
        highs[count] = high;
        lows[count] = low;
        texts[count] = text;
        count++;
    }

    public int count() {
        return count;
    }

    public FieldKey key(int position) {
        return keys[position];
    }

    /** The number, flag (1 or 0) or lower half of the address at {@code position}. */
    public long low(int position) {
        return lows[position];
    }

    /** The upper half of an IPv6 address at {@code position}; zero otherwise. */
    public long high(int position) {
        return highs[position];
    }

    public String text(int position) {
        return texts[position];
    }
}
