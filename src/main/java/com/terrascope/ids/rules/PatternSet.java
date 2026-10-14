package com.terrascope.ids.rules;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Aho–Corasick over many byte patterns, case-insensitive (ASCII): one pass over a buffer reports
 * every pattern it contains. Transitions are sparse (sorted byte keys per state) with failure links,
 * so tens of thousands of patterns take a few megabytes; the root keeps a full table. Built once,
 * then read by one thread at a time. Several patterns may share an id.
 */
final class PatternSet {

    private int count = 1;
    private byte[][] keys = new byte[64][];
    private int[][] targets = new int[64][];
    private int[][] outputs = new int[64][];
    private int[] fail;
    private int[] root;
    private boolean built;

    PatternSet() {
        keys[0] = new byte[0];
        targets[0] = new int[0];
        outputs[0] = new int[0];
    }

    void add(byte[] pattern, int id) {
        if (built) {
            throw new IllegalStateException("already built");
        }
        int state = 0;
        for (byte b : pattern) {
            byte c = lower(b);
            int to = child(state, c);
            if (to < 0) {
                to = newState();
                link(state, c, to);
            }
            state = to;
        }
        int[] out = outputs[state];
        int[] grown = Arrays.copyOf(out, out.length + 1);
        grown[out.length] = id;
        outputs[state] = grown;
    }

    private int newState() {
        if (count == keys.length) {
            int size = keys.length * 2;
            keys = Arrays.copyOf(keys, size);
            targets = Arrays.copyOf(targets, size);
            outputs = Arrays.copyOf(outputs, size);
        }
        keys[count] = new byte[0];
        targets[count] = new int[0];
        outputs[count] = new int[0];
        return count++;
    }

    private int child(int state, byte c) {
        int i = Arrays.binarySearch(keys[state], c);
        return i >= 0 ? targets[state][i] : -1;
    }

    private void link(int state, byte c, int to) {
        byte[] k = keys[state];
        int[] t = targets[state];
        int at = -(Arrays.binarySearch(k, c) + 1);
        byte[] nk = new byte[k.length + 1];
        int[] nt = new int[t.length + 1];
        System.arraycopy(k, 0, nk, 0, at);
        System.arraycopy(t, 0, nt, 0, at);
        nk[at] = c;
        nt[at] = to;
        System.arraycopy(k, at, nk, at + 1, k.length - at);
        System.arraycopy(t, at, nt, at + 1, t.length - at);
        keys[state] = nk;
        targets[state] = nt;
    }

    void build() {
        fail = new int[count];
        root = new int[256];
        for (int c = 0; c < 256; c++) {
            int to = child(0, (byte) c);
            root[c] = Math.max(to, 0);
        }
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int to : targets[0]) {
            fail[to] = 0;
            queue.add(to);
        }
        while (!queue.isEmpty()) {
            int state = queue.poll();
            byte[] k = keys[state];
            int[] t = targets[state];
            for (int i = 0; i < k.length; i++) {
                int to = t[i];
                fail[to] = step(fail[state], k[i]);
                int[] inherited = outputs[fail[to]];
                if (inherited.length > 0) {
                    int[] own = outputs[to];
                    int[] merged = Arrays.copyOf(own, own.length + inherited.length);
                    System.arraycopy(inherited, 0, merged, own.length, inherited.length);
                    outputs[to] = merged;
                }
                queue.add(to);
            }
        }
        built = true;
    }

    /** The state after reading {@code c} in {@code state}, following failure links. */
    private int step(int state, byte c) {
        int s = state;
        while (true) {
            if (s == 0) {
                return built || root != null ? root[c & 0xFF] : Math.max(child(0, c), 0);
            }
            int to = child(s, c);
            if (to >= 0) {
                return to;
            }
            s = fail[s];
        }
    }

    /** Sets the bit of every pattern id found in {@code data}. */
    void scan(byte[] data, BitSet found) {
        int state = 0;
        for (byte b : data) {
            state = step(state, lower(b));
            for (int id : outputs[state]) {
                found.set(id);
            }
        }
    }

    boolean empty() {
        return count == 1;
    }

    private static byte lower(byte b) {
        return b >= 'A' && b <= 'Z' ? (byte) (b + 32) : b;
    }
}
