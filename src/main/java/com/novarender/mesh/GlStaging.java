package com.novarender.mesh;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Packs a finished {@link SectionMesh} into render-thread-ready staging
 * buffers for the GL pipeline (see render/gl package docs). Pure Java,
 * mesh-owned: this class knows the vertex format, the GL side knows
 * buffers/allocator/batch.
 *
 * <p>Per non-empty layer, one {@link Staging} is produced:
 * {@code vertexBytes} followed by {@code indexBytes} in a single
 * little-endian {@link ByteBuffer} (uint32 indices; vertex bytes are a
 * multiple of 16, so the index offset inside the buffer is 4-aligned as
 * the indirect-draw path requires). {@code baseVertex} is 0 relative to
 * the staging buffer — the caller adds its region offset divided by the
 * vertex stride when it builds the batch entry. {@code indexCount} and
 * the layer/material ints are ready to drop into a batch entry.
 *
 * <p>Material ids: {@code materialId} here is the single atlas material
 * (0) for every layer — per-block material ids only drive translucent
 * culling inside the builder, never draw sorting. {@code layerId} is the
 * stable enum-to-int mapping the batch sorts on.
 */
public final class GlStaging {
    public static final int MATERIAL_ATLAS = 0;

    private GlStaging() {}

    /** Stable layer ids for batch sorting (matches {@link RenderLayer} ordinals). */
    public static int layerId(RenderLayer layer) {
        return layer.ordinal();
    }

    /** Ready-to-upload staging for one layer of one section. */
    public record Staging(RenderLayer layer, int layerId, int materialId,
                          ByteBuffer vertexAndIndexBytes, int vertexCount, int indexCount,
                          int indexOffsetInBufferBytes) {
        public int vertexBytes() { return vertexCount * VertexFormat.STRIDE_BYTES; }
        public int totalBytes() { return vertexAndIndexBytes.remaining(); }
        /** Batch {@code baseVertex} contribution of this staging's region offset. */
        public int baseVertexForRegionOffset(int regionOffsetBytes) {
            return regionOffsetBytes / VertexFormat.STRIDE_BYTES;
        }
    }

    /** Pack all non-empty layers (empty layers are skipped, in enum order). */
    public static Staging[] stage(SectionMesh mesh) {
        Staging[] out = new Staging[RenderLayer.values().length];
        int n = 0;
        for (RenderLayer layer : RenderLayer.values()) {
            LayerMesh lm = mesh.layer(layer);
            if (lm.isEmpty()) continue;
            int[] verts = lm.vertexArray();
            int[] idx = lm.indexArray();
            ByteBuffer buf = ByteBuffer.allocate((verts.length + idx.length) * 4)
                    .order(ByteOrder.LITTLE_ENDIAN);
            buf.asIntBuffer().put(verts);
            int indexOffset = verts.length * 4;
            if ((indexOffset & 3) != 0) {
                throw new IllegalStateException("index offset not 4-aligned: " + indexOffset);
            }
            java.nio.IntBuffer idxView = buf.slice(indexOffset, idx.length * 4)
                    .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            idxView.put(idx);
            buf.position(0);
            out[n++] = new Staging(layer, layerId(layer), MATERIAL_ATLAS, buf,
                    lm.vertexCount(), lm.indexCount(), indexOffset);
        }
        Staging[] trimmed = new Staging[n];
        System.arraycopy(out, 0, trimmed, 0, n);
        return trimmed;
    }
}
