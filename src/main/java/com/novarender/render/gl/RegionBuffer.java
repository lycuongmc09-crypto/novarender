package com.novarender.render.gl;

import java.nio.ByteBuffer;

/**
 * One GPU buffer backed by a {@link RegionAllocator}: chunk sections get
 * stable byte ranges, uploads go through the {@link RenderDevice}.
 *
 * <p>Upload strategy is picked once from capabilities:
 * <ul>
 *   <li><b>PERSISTENT_MAPPED</b> (GL 4.4): writes land directly in the mapped
 *       view — zero copies into staging beyond the mesher's own arrays.</li>
 *   <li><b>SUB_DATA</b> (GL 3.3): writes are {@code glBufferSubData} copies from
 *       the mesher's staging slice. Safe against in-flight draws only for
 *       regions the GPU is not currently reading; chunk rebuilds must not
 *       reuse a range still on screen this frame (double-buffer arenas).</li>
 *   <li><b>ORPHANING</b> is not a mode but an escape hatch:
 *       {@link #orphanAndReset()} reallocates the whole buffer and resets the
 *       allocator. Only valid once previous draws against the old storage
 *       have been submitted this frame — the caller rotates 2+ RegionBuffers
 *       per frame slot.</li>
 * </ul>
 */
public final class RegionBuffer {

    public enum UploadMode { PERSISTENT_MAPPED, SUB_DATA }

    private final RenderDevice device;
    private final RegionAllocator allocator;
    private final int bufferId;
    private final UploadMode mode;
    private ByteBuffer mappedView; // non-null only in PERSISTENT_MAPPED mode

    public RegionBuffer(RenderDevice device, int capacityBytes) {
        this(device, capacityBytes, 4096);
    }

    public RegionBuffer(RenderDevice device, int capacityBytes, int pageSize) {
        this.device = device;
        this.allocator = new RegionAllocator(capacityBytes, pageSize);
        this.bufferId = device.createBuffer(allocator.capacity());
        if (device.capabilities().persistentMapped()) {
            mappedView = device.mapPersistent(bufferId, allocator.capacity());
            mode = mappedView != null ? UploadMode.PERSISTENT_MAPPED : UploadMode.SUB_DATA;
        } else {
            mode = UploadMode.SUB_DATA;
        }
    }

    public int bufferId() { return bufferId; }
    public RegionAllocator allocator() { return allocator; }
    public UploadMode mode() { return mode; }
    public int capacity() { return allocator.capacity(); }

    /** Reserve space for one chunk section. INVALID handle = arena full. */
    public RegionAllocator.Handle allocate(int sizeBytes) { return allocate(sizeBytes, 16); }

    public RegionAllocator.Handle allocate(int sizeBytes, int alignment) {
        return allocator.alloc(sizeBytes, alignment);
    }

    public void free(RegionAllocator.Handle h) { allocator.free(h); }

    /**
     * Upload little-endian int words (mesher vertex/index payloads) into the
     * handle's range. PERSISTENT_MAPPED writes through the mapped IntBuffer
     * view (zero-copy); SUB_DATA goes through the device. Handle size must
     * be exactly {@code count*4}.
     */
    public void uploadInts(RegionAllocator.Handle h, int[] data, int dataOffset, int count) {
        if (!h.isValid()) throw new IllegalArgumentException("upload to INVALID handle");
        if (count * 4 != h.size()) {
            throw new IllegalArgumentException("int payload " + (count * 4) + "B != handle " + h.size() + "B");
        }
        if (mode == UploadMode.PERSISTENT_MAPPED) {
            mappedView.order(java.nio.ByteOrder.LITTLE_ENDIAN); // GL buffers are LE on x86/ARM hosts
            mappedView.asIntBuffer().position(h.offset() / 4);
            mappedView.asIntBuffer().put(data, dataOffset, count);
        } else {
            device.bufferSubDataInts(bufferId, h.offset(), data, dataOffset, count);
        }
    }

    /** Copy {@code staging} (remaining bytes) into the handle's range. */
    public void upload(RegionAllocator.Handle h, ByteBuffer staging) {
        if (!h.isValid()) throw new IllegalArgumentException("upload to INVALID handle");
        if (staging.remaining() != h.size()) {
            throw new IllegalArgumentException(
                    "staging " + staging.remaining() + "B != handle " + h.size() + "B");
        }
        if (mode == UploadMode.PERSISTENT_MAPPED) {
            ByteBuffer view = mappedView.duplicate();
            view.position(h.offset());
            view.put(staging);
        } else {
            device.bufferSubData(bufferId, h.offset(), staging);
        }
    }

    /**
     * Discard all contents and reset allocation. The old GL storage stays
     * alive on the GPU until already-submitted draws retire — this is the
     * textbook orphaning pattern, but the caller must guarantee no pending
     * draw still references ranges allocated before this call (frame rotation).
     */
    public void orphanAndReset() {
        if (mode == UploadMode.PERSISTENT_MAPPED) device.unmap(bufferId);
        device.orphanBuffer(bufferId, allocator.capacity());
        if (mode == UploadMode.PERSISTENT_MAPPED) mappedView = device.mapPersistent(bufferId, allocator.capacity());
        allocator.reset();
    }

    public void close() {
        if (mode == UploadMode.PERSISTENT_MAPPED) device.unmap(bufferId);
        device.deleteBuffer(bufferId);
    }
}
