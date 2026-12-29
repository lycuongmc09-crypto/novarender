package com.novarender.render.gl;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Every GL call the chunk pipeline needs, behind one interface so the
 * allocator/batch logic runs headless against {@link FakeRenderDevice}.
 *
 * <p>Buffer/VAO ids are simple ints (0 = none). Implementations must not
 * throw on the fallback paths — capability gaps are handled internally
 * (see {@link GlCapabilities}).
 */
public interface RenderDevice {

    GlCapabilities capabilities();

    // ---- buffers -------------------------------------------------------

    /** Create an immutable-size buffer of {@code capacityBytes}. */
    int createBuffer(int capacityBytes);

    void deleteBuffer(int bufferId);

    /** (Re)allocate storage, discarding old contents — GL "orphaning". */
    void orphanBuffer(int bufferId, int capacityBytes);

    /** Copy {@code data} (remaining()) into the buffer at {@code offset}. */
    void bufferSubData(int bufferId, int offset, ByteBuffer data);

    /**
     * Upload little-endian {@code int} words into the buffer at {@code offset}
     * (vec4-vertex / uint32-index payloads from the mesher). Mesher arrays are
     * {@code int[]}; this wraps them as LE bytes without copying the array.
     * Default impl views the array as a {@link ByteBuffer} — zero-copy for
     * persistent-mapped buffers apart from the wrapper object.
     */
    default void bufferSubDataInts(int bufferId, int offset, int[] data, int dataOffset, int count) {
        ByteBuffer bytes = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN);
        bytes.asIntBuffer().put(data, dataOffset, count);
        bufferSubData(bufferId, offset, bytes);
    }

    /**
     * Map the whole buffer persistently (GL 4.4). Returns null when
     * unsupported — callers fall back to {@link #bufferSubData}.
     * The returned buffer is a direct view; writes are visible without unmap.
     */
    ByteBuffer mapPersistent(int bufferId, int capacityBytes);

    void unmap(int bufferId);

    // ---- vertex arrays ---------------------------------------------------

    int createVertexArray();

    void deleteVertexArray(int vaoId);

    void bindVertexArray(int vaoId);

    /** Bind an element/index buffer to the currently bound VAO. */
    void bindElementBuffer(int bufferId);

    /**
     * Describe one vertex attribute against a bound array buffer.
     * {@code divisor} 0 = per-vertex, >0 = per-instance.
     */
    void vertexAttrib(int index, int components, int glType, boolean normalized,
                      int strideBytes, long offsetBytes, int divisor);

    /**
     * Integer vertex attribute ({@code glVertexAttribIPointer}, GL 3.3 core).
     * The mesher's vertex format is 4 packed int words, so all four words are
     * integer attributes (indices 0..3, offsets 0/4/8/12, stride 16).
     * Must be bound while the target array buffer is bound.
     */
    default void vertexAttribI(int index, int components, int glType,
                               int strideBytes, long offsetBytes) {
        throw new UnsupportedOperationException("device does not support integer vertex attributes");
    }

    // ---- draw --------------------------------------------------------------

    /**
     * PRIMARY draw path (Sodium-style, see RESEARCH.md): one
     * {@code glMultiDrawElementsBaseVertex} call fed by three CPU-filled int
     * arrays — element counts, base vertices, and element pointers
     * (first-index offsets in indices). Implementations may fall back to a
     * per-draw loop when the native call is unavailable; the recorded draws
     * are identical either way. Arrays are read, never retained.
     *
     * @param elementCounts  per-draw index counts   ({@code count})
     * @param baseVertices   per-draw vertex offsets ({@code baseVertex})
     * @param elementOffsets per-draw first index   ({@code firstIndex}, in indices)
     */
    default void multiDrawElementsBaseVertex(int drawCount, int[] elementCounts,
                                             int[] baseVertices, int[] elementOffsets) {
        for (int i = 0; i < drawCount; i++) {
            drawElements(elementCounts[i], elementOffsets[i] * 4, baseVertices[i]);
        }
    }

    /**
     * Draw {@code drawCount} indirect commands from {@code indirectBufferId}
     * starting at byte {@code indirectOffset}. Implementations choose
     * multi-draw-indirect, a loop of indirect draws, or a loop of plain
     * draws based on capabilities — same result, different call count.
     * Command stride is always {@link IndirectDrawCommand#SIZE_BYTES} (20)
     * and the index type is unsigned int indices, matching chunk meshing.
     */
    void multiDrawElementsIndirect(int indirectBufferId, long indirectOffset, int drawCount);

    /** Plain indexed draw fallback (also the escape hatch for debugging). */
    void drawElements(int indexCount, int indexOffsetBytes, int baseVertex);

    // ---- lifecycle ---------------------------------------------------------

    /** Release every buffer/VAO this device created. Safe to call once. */
    void close();
}
