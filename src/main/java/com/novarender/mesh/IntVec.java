package com.novarender.mesh;

import java.util.Arrays;

/**
 * Minimal growable int array (no boxing, no stream overhead). Not
 * thread-safe: one builder/worker owns one instance. Ownership of a
 * finished {@code IntVec} transfers to the consumer via
 * {@link LayerMesh} — the builder never touches it after handoff.
 */
public final class IntVec {
    private int[] data;
    private int size;

    public IntVec() { this(1024); }

    public IntVec(int initialCapacity) {
        data = new int[Math.max(16, initialCapacity)];
    }

    public void add(int value) {
        ensure(size + 1);
        data[size++] = value;
    }

    public int get(int index) { return data[index]; }
    public int size() { return size; }
    public boolean isEmpty() { return size == 0; }

    /** Trimmed copy — safe to hand to GL upload code. */
    public int[] toArray() { return Arrays.copyOf(data, size); }

    /** Blocked-rect hint: subarrays are not copied; callers use {@link #toArray}. */
    int[] backing() { return data; }

    private void ensure(int needed) {
        if (needed > data.length) {
            data = Arrays.copyOf(data, Math.max(needed, data.length << 1));
        }
    }
}
