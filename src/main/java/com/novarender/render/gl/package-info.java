/**
 * OpenGL rendering pipeline for novarender chunks.
 *
 * <h2>GL version / features / fallbacks</h2>
 * <ul>
 *   <li><b>Required:</b> OpenGL 3.3 core — VAOs, VBO/EBO, {@code glBufferSubData},
 *       {@code glBufferData} orphaning (re-{@code glBufferData} with null data).</li>
 *   <li><b>Preferred:</b> OpenGL 4.3 core {@code glMultiDrawElementsIndirect}
 *       ({@code ARB_multi_draw_indirect}), OpenGL 4.4 core buffer storage +
 *       persistent mapping ({@code ARB_buffer_storage}).</li>
 *   <li><b>Fallback 1</b> (no multi-draw-indirect): one
 *       {@code glDrawElementsIndirect} call per draw (OpenGL 4.0 /
 *       {@code ARB_draw_indirect}).</li>
 *   <li><b>Fallback 2</b> (no indirect at all): one {@code glDrawElements}
 *       per draw with {@code baseVertex}.</li>
 *   <li><b>Fallback 3</b> (no persistent mapping): staging ring uploaded with
 *       {@code glBufferSubData}, or full-buffer orphaning via
 *       {@link RegionBuffer#orphanAndReset()} when the arena is bump-exhausted.
 *       Orphaning is only safe once the previous frame's draws using the old
 *       storage have been submitted (double/triple buffering is the caller's
 *       frame-rotation job).</li>
 * </ul>
 * All GL entry points sit behind {@link RenderDevice}; the allocator, batch
 * sorter and {@link FakeRenderDevice} are pure Java and unit-testable headless.
 *
 * <h2>Integration contract</h2>
 * <ul>
 *   <li><b>Mesher:</b> produce per-chunk vertex/index bytes in your own staging
 *       arrays, then {@code RegionBuffer.allocate(size, align)} +
 *       {@code upload(handle, stagingSlice)}; build a
 *       {@link ChunkRenderBatch.Entry} with the returned offsets and one
 *       {@code DrawElementsIndirectCommand} per chunk section (20-byte struct:
 *       count, instanceCount=1, firstIndex, baseVertex, baseInstance=0).
 *       Map your layer/material enums to stable {@code int} ids once, in one
 *       place — the batch only sorts on those ints.</li>
 *   <li><b>Chunks/culling worker:</b> feed visible sections into the batch in
 *       any order, call {@code sort()} once per frame, then iterate
 *       {@code groups()} — each group shares (layer, material) so program/texture
 *       state changes happen once per group. Free handles back to the allocator
 *       when a chunk unloads or is rebuilt; rebuild = free + alloc again.</li>
 *   <li><b>Threading:</b> allocator + batch are confined to the thread that
 *       uploads/builds (mesher worker hands staging buffers off; only the
 *       render thread touches {@code RegionAllocator}/{@code RegionBuffer}/
 *       {@code RenderDevice}). No allocation happens per-vertex or per-draw:
 *       entries are pooled, the sort reuses backing arrays.</li>
 * </ul>
 */
package com.novarender.render.gl;
