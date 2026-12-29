package com.novarender.render.gl;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Per-frame list of chunk-section draws, sorted by (layer, material, chunk)
 * so the render loop changes program/texture/blend state once per
 * {@link DrawGroup} instead of once per chunk.
 *
 * <p>Entries live in a pooled array that only grows (doubling) — sorting and
 * drawing allocate nothing. A plain {@code Arrays.sort} on the pooled array
 * is fine here: one sort per frame over at most thousands of entries, and it
 * never runs per-vertex.
 *
 * <p>Layer/material are caller-assigned stable ints (Mesher owns the enum →
 * int mapping). {@code chunkKey} is any unique sortable id per section
 * (e.g. packed section coords) and only breaks ties deterministically.
 */
public final class ChunkRenderBatch {

    /** One chunk section draw. Offsets are byte offsets inside the region buffers. */
    public record Entry(int layer, int materialId, long chunkKey,
                        int vertexOffsetBytes, int indexOffsetBytes,
                        int indexCount, int baseVertex) {}

    /** Consecutive entries sharing layer+material after sorting. */
    public record DrawGroup(int layer, int materialId, int startIndex, int count) {}

    private static final Comparator<Entry> ORDER = Comparator
            .comparingInt(Entry::layer)
            .thenComparingInt(Entry::materialId)
            .thenComparingLong(Entry::chunkKey);

    private Entry[] entries = new Entry[64];
    private int size;
    private boolean sorted = true; // empty list is trivially sorted

    public void add(Entry e) {
        if (size == entries.length) entries = Arrays.copyOf(entries, entries.length * 2);
        entries[size++] = e;
        sorted = false;
    }

    public void clear() { size = 0; sorted = true; }

    public int size() { return size; }
    public boolean isSorted() { return sorted; }

    /** Sort by (layer, material, chunkKey). Idempotent; call once per frame. */
    public void sort() {
        if (!sorted) {
            Arrays.sort(entries, 0, size, ORDER);
            sorted = true;
        }
    }

    public Entry entryAt(int i) { return entries[i]; }

    /** Groups in draw order. Caller must have called {@link #sort()} first. */
    public DrawGroup[] groups() {
        if (!sorted) throw new IllegalStateException("call sort() before groups()");
        if (size == 0) return new DrawGroup[0];
        DrawGroup[] groups = new DrawGroup[8];
        int groupsUsed = 0, runStart = 0;
        for (int i = 1; i <= size; i++) {
            boolean boundary = i == size
                    || entries[i].layer() != entries[runStart].layer()
                    || entries[i].materialId() != entries[runStart].materialId();
            if (boundary) {
                if (groupsUsed == groups.length) groups = Arrays.copyOf(groups, groups.length * 2);
                Entry first = entries[runStart];
                groups[groupsUsed++] = new DrawGroup(first.layer(), first.materialId(), runStart, i - runStart);
                runStart = i;
            }
        }
        return groupsUsed == groups.length ? groups : Arrays.copyOf(groups, groupsUsed);
    }

    /**
     * Write one indirect command per sorted entry into {@code dst} starting at
     * {@code dstOffset} (byte offset 0 of a fresh staging buffer is typical).
     * {@code firstIndex} is expressed in indices: indexOffsetBytes / 4, since
     * indices are uint32 — the mesher's index offsets must be 4-aligned.
     * Returns bytes written ({@code size * 20}).
     */
    public int writeIndirectCommands(ByteBuffer dst, int dstOffset) {
        if (!sorted) sort();
        for (int i = 0; i < size; i++) {
            Entry e = entries[i];
            int off = dstOffset + i * IndirectDrawCommand.SIZE_BYTES;
            dst.putInt(off, e.indexCount());
            dst.putInt(off + 4, 1); // instanceCount
            dst.putInt(off + 8, e.indexOffsetBytes() / 4);
            dst.putInt(off + 12, e.baseVertex());
            dst.putInt(off + 16, 0); // baseInstance
        }
        return size * IndirectDrawCommand.SIZE_BYTES;
    }

    /** Total indirect-buffer bytes this batch needs. */
    public int indirectBytes() { return size * IndirectDrawCommand.SIZE_BYTES; }

    // ---- Sodium-style CPU-filled multi-draw arrays ------------------------
    // glMultiDrawElementsBaseVertex triplets: (count, baseVertex, firstIndex)
    // per entry, written into caller-owned pooled arrays (no alloc per frame).

    /** Element counts for entries [{@code start}, {@code start+count}) in sort order. */
    public void fillElementCounts(int start, int count, int[] dst) {
        for (int i = 0; i < count; i++) dst[i] = entries[start + i].indexCount();
    }

    /** Base vertices for entries [{@code start}, {@code start+count}) in sort order. */
    public void fillBaseVertices(int start, int count, int[] dst) {
        for (int i = 0; i < count; i++) dst[i] = entries[start + i].baseVertex();
    }

    /** First-index offsets (indices, byte offset / 4) for the range. */
    public void fillElementOffsets(int start, int count, int[] dst) {
        for (int i = 0; i < count; i++) dst[i] = entries[start + i].indexOffsetBytes() / 4;
    }

    /** Issue the primary BaseVertex multi-draw for one sorted group. */
    public void drawGroup(RenderDevice device, DrawGroup group,
                          int[] counts, int[] baseVertices, int[] elementOffsets) {
        if (!sorted) throw new IllegalStateException("call sort() before drawGroup()");
        fillElementCounts(group.startIndex(), group.count(), counts);
        fillBaseVertices(group.startIndex(), group.count(), baseVertices);
        fillElementOffsets(group.startIndex(), group.count(), elementOffsets);
        device.multiDrawElementsBaseVertex(group.count(), counts, baseVertices, elementOffsets);
    }
}
