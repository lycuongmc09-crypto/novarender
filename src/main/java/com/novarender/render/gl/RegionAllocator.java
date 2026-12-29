package com.novarender.render.gl;

import java.util.ArrayList;

/**
 * Bump + freelist allocator over one fixed-capacity byte region (one GL buffer).
 *
 * <p>Allocation order: best-fit freelist block first (recycled chunk slots),
 * otherwise linear bump from the high-water mark. Freed blocks coalesce with
 * neighbours, so repeated free/alloc of chunk-sized slots does not fragment
 * into unusability. {@link #reset()} is O(1) (bump back to 0) and intended for
 * whole-arena retirement (orphaning), never per-frame churn.
 *
 * <p>Sizes/offsets are byte counts. The region capacity and every returned
 * offset are aligned to {@code pageSize} boundaries where the caller asks for
 * page alignment; default vertex alignment is 16 bytes (16-byte vectors).
 *
 * <p><b>Not thread-safe:</b> confine to the render/upload thread. Mesher
 * workers hand staging bytes over a queue; only that thread allocates.
 * No allocation happens per-vertex — one handle per chunk section.
 */
public final class RegionAllocator {

    /** One live allocation. {@code generation} invalidates handles after reset/free. */
    public record Handle(int offset, int size, int generation) {
        public static final Handle INVALID = new Handle(-1, 0, -1);
        public boolean isValid() { return offset >= 0 && size > 0; }
    }

    private record Block(int offset, int size) {}

    private final int capacity;
    private final int pageSize;
    private final ArrayList<Block> freeBlocks = new ArrayList<>(); // sorted by offset
    private int bump;
    private int generation;
    private int liveBytes;

    /** @param capacityBytes region size, rounded up to {@code pageSize}
     *  @param pageSize alignment/staging granularity, power of two (4096 typical) */
    public RegionAllocator(int capacityBytes, int pageSize) {
        if (pageSize <= 0 || (pageSize & (pageSize - 1)) != 0) {
            throw new IllegalArgumentException("pageSize must be a power of two: " + pageSize);
        }
        if (capacityBytes <= 0) throw new IllegalArgumentException("capacityBytes <= 0");
        this.pageSize = pageSize;
        this.capacity = alignUp(capacityBytes, pageSize);
    }

    public RegionAllocator(int capacityBytes) {
        this(capacityBytes, 4096);
    }

    public int capacity() { return capacity; }
    public int pageSize() { return pageSize; }
    public int liveBytes() { return liveBytes; }
    public int freeBytes() { return capacity - liveBytes; }
    /** Bytes above the bump pointer (never-yet-handed-out space). */
    public int bumpRemaining() { return capacity - bump; }
    public int generation() { return generation; }

    /** Largest single block a new allocation could land in (freelist or bump tail). */
    public int largestFreeBlock() {
        int best = bumpRemaining();
        for (Block b : freeBlocks) best = Math.max(best, b.size());
        return best;
    }

    /** Fragmentation heuristic: 0 = perfectly packed, ~1 = badly scattered. */
    public double fragmentation() {
        int free = freeBytes();
        if (free <= 0) return 0.0;
        return 1.0 - (double) largestFreeBlock() / (double) free;
    }

    public Handle alloc(int size) { return alloc(size, 16); }

    /**
     * Allocate {@code size} bytes at the next {@code alignment} boundary.
     * Returns {@link Handle#INVALID} (never throws) when nothing fits —
     * caller decides: evict/rebuild elsewhere, grow, or orphan+reset.
     */
    public Handle alloc(int size, int alignment) {
        if (size <= 0) return Handle.INVALID;
        if (alignment <= 0 || (alignment & (alignment - 1)) != 0) {
            throw new IllegalArgumentException("alignment must be a power of two: " + alignment);
        }
        // 1) Best-fit freelist block (keeps bump tail intact for sequential builds).
        int bestIdx = -1, bestWaste = Integer.MAX_VALUE;
        for (int i = 0; i < freeBlocks.size(); i++) {
            Block b = freeBlocks.get(i);
            int aligned = alignUp(b.offset(), alignment);
            int pad = aligned - b.offset();
            if (pad + size <= b.size() && b.size() + pad - size < bestWaste) {
                bestIdx = i; bestWaste = b.size() + pad - size;
            }
        }
        if (bestIdx >= 0) {
            Block b = freeBlocks.remove(bestIdx);
            int aligned = alignUp(b.offset(), alignment);
            int pad = aligned - b.offset();
            int tailStart = aligned + size;
            int tailSize = b.offset() + b.size() - tailStart;
            if (pad > 0) insertFreeAt(b.offset(), pad);
            if (tailSize > 0) insertFreeAt(tailStart, tailSize);
            liveBytes += size;
            return new Handle(aligned, size, generation);
        }
        // 2) Bump pointer. Alignment padding becomes a real free block so
        // neighbouring frees can coalesce through it (no stranded pad leaks).
        int aligned = alignUp(bump, alignment);
        if (aligned + size > capacity) return Handle.INVALID;
        if (aligned > bump) insertFreeAt(bump, aligned - bump);
        bump = aligned + size;
        liveBytes += size;
        return new Handle(aligned, size, generation);
    }

    /** Free a handle from this allocator. Stale/foreign/invalid handles are ignored. */
    public void free(Handle h) {
        if (h == null || !h.isValid() || h.generation() != generation) return;
        if (h.offset() + h.size() > capacity) return;
        liveBytes -= h.size();
        addFreeCoalescing(h.offset(), h.size());
    }

    /** Retire the whole region. All outstanding handles become stale. O(1). */
    public void reset() {
        bump = 0;
        liveBytes = 0;
        freeBlocks.clear();
        generation++;
    }

    private void insertFreeAt(int offset, int size) {
        int i = 0;
        while (i < freeBlocks.size() && freeBlocks.get(i).offset() < offset) i++;
        freeBlocks.add(i, new Block(offset, size));
    }

    private void addFreeCoalescing(int offset, int size) {
        // Find insertion point, merge with previous and/or next neighbour.
        int i = 0;
        while (i < freeBlocks.size() && freeBlocks.get(i).offset() < offset) i++;
        int newOffset = offset, newSize = size, start = i;
        if (i > 0) {
            Block prev = freeBlocks.get(i - 1);
            if (prev.offset() + prev.size() == offset) {
                newOffset = prev.offset();
                newSize += prev.size();
                start = i - 1;
            }
        }
        int end = i;
        while (end < freeBlocks.size() && freeBlocks.get(end).offset() == newOffset + newSize) {
            newSize += freeBlocks.get(end).size();
            end++;
        }
        freeBlocks.subList(start, end).clear();
        freeBlocks.add(start, new Block(newOffset, newSize));
    }

    public static int alignUp(int value, int alignment) {
        return (value + alignment - 1) & ~(alignment - 1);
    }
}
