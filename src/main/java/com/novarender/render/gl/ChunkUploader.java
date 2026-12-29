package com.novarender.render.gl;

import com.novarender.mesh.GlStaging;
import com.novarender.mesh.SectionMesh;

import java.util.ArrayList;
import java.util.List;

/**
 * Render-thread adapter between mesher output and the GL arenas/batch.
 * This is the scheduler apply-phase callback target:
 * {@code scheduler.applyConsumer(uploader::upload)} where the scheduler is
 * {@code ChunkTaskScheduler<SectionMesh>} and apply runs on the main/render
 * thread via {@code drainApply(budgetMs)} — stale results never reach here.
 *
 * <p>Wire format (Mesher-locked): per layer, {@link GlStaging#stage} packs
 * vertex bytes followed by index bytes in one LE {@link java.nio.ByteBuffer}.
 * We allocate ONCE per layer from the matching arena (vertex arena for
 * vertices, index arena for indices — or a single shared arena if the caller
 * wires the same {@link RegionBuffer} for both), upload the whole slice, and
 * emit one batch {@link ChunkRenderBatch.Entry}:
 * {@code baseVertex = vertexOffset / 16} (mesher indices are section-local),
 * {@code indexOffsetBytes = regionIndexOffset + stagingIndexOffset} (always
 * 4-aligned: vertex bytes are a multiple of 16), {@code materialId = 0}
 * (single atlas), {@code layerId = RenderLayer} ordinal.
 */
public final class ChunkUploader {

    /** Live handles for one uploaded section (free all on unload/rebuild). */
    public record UploadedSection(RegionBuffer vertices, RegionBuffer indices,
                                  List<RegionAllocator.Handle> vertexHandles,
                                  List<RegionAllocator.Handle> indexHandles) {}

    private final RegionBuffer vertexBuffer;
    private final RegionBuffer indexBuffer;
    private final ChunkRenderBatch batch;

    public ChunkUploader(RegionBuffer vertexBuffer, RegionBuffer indexBuffer, ChunkRenderBatch batch) {
        this.vertexBuffer = vertexBuffer;
        this.indexBuffer = indexBuffer;
        this.batch = batch;
    }

    /**
     * Upload one section (scheduler apply Consumer target). Returns handles,
     * or {@code null} if either arena is full — nothing is half-uploaded:
     * partial allocations from earlier layers are rolled back first.
     */
    public UploadedSection upload(SectionMesh mesh) {
        GlStaging.Staging[] staged = GlStaging.stage(mesh);
        if (staged.length == 0) {
            return new UploadedSection(vertexBuffer, indexBuffer, List.of(), List.of());
        }
        List<RegionAllocator.Handle> vHandles = new ArrayList<>(staged.length);
        List<RegionAllocator.Handle> iHandles = new ArrayList<>(staged.length);
        long chunkKey = packChunkKey(mesh);
        for (GlStaging.Staging s : staged) {
            int vBytes = s.vertexBytes();
            int iBytes = s.indexCount() * 4;
            var vh = vertexBuffer.allocate(vBytes, 16);
            var ih = indexBuffer.allocate(iBytes, 4);
            if (!vh.isValid() || !ih.isValid()) {
                rollback(vHandles, iHandles);
                return null;
            }
            // Single staging slice: verts at [0, vBytes), indices after.
            // Upload each piece via a bounded duplicate (position untouched
            // on the mesher's buffer beyond what stage() set).
            java.nio.ByteBuffer slice = s.vertexAndIndexBytes();
            java.nio.ByteBuffer vView = slice.duplicate();
            vView.limit(vBytes);
            java.nio.ByteBuffer iView = slice.duplicate();
            iView.position(s.indexOffsetInBufferBytes());
            iView.limit(s.indexOffsetInBufferBytes() + iBytes);
            vertexBuffer.upload(vh, vView);
            indexBuffer.upload(ih, iView);
            vHandles.add(vh);
            iHandles.add(ih);
            batch.add(new ChunkRenderBatch.Entry(
                    s.layerId(), s.materialId(), chunkKey,
                    vh.offset(), ih.offset(), s.indexCount(),
                    vh.offset() / 16));
        }
        return new UploadedSection(vertexBuffer, indexBuffer, vHandles, iHandles);
    }

    /** Free a previously uploaded section's ranges back to both arenas. */
    public void free(UploadedSection section) {
        if (section == null) return;
        section.vertexHandles().forEach(vertexBuffer::free);
        section.indexHandles().forEach(indexBuffer::free);
    }

    private void rollback(List<RegionAllocator.Handle> v, List<RegionAllocator.Handle> i) {
        v.forEach(vertexBuffer::free);
        i.forEach(indexBuffer::free);
    }

    /** Deterministic sortable key from section coords (x,z dominant, then y). */
    private static long packChunkKey(SectionMesh mesh) {
        int ox = mesh.origin().sectionX(), oy = mesh.origin().sectionY(), oz = mesh.origin().sectionZ();
        return (((long) (ox & 0xFFFFF) << 32) | ((long) (oz & 0xFFFFF) << 12) | (oy & 0xFFF));
    }
}
