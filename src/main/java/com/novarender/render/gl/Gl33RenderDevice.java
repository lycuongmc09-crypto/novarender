package com.novarender.render.gl;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Real {@link RenderDevice} on LWJGL OpenGL 3.3+.
 *
 * <p>Feature ladder (see {@link GlCapabilities}): PRIMARY =
 * {@code glMultiDrawElementsBaseVertex} (CPU-filled triplets, Sodium-style,
 * GL 3.2+); indirect-draw path retained as secondary; persistent mapping →
 * {@code bufferSubData}.
 * Capability detection intentionally keys off core-version flags only
 * ({@code OpenGL40/43/44}) — conservative on 3.3+ARB-extension drivers, but
 * the fallbacks make that a performance difference, never a correctness one.
 *
 * <p>Must be created/used on the render thread with a current GL context.
 * The {@link #probe()} factory reads the live context; the caps-taking
 * constructor exists for wiring the same code in tests/tools.
 */
public final class Gl33RenderDevice implements RenderDevice {

    private final GlCapabilities caps;
    private final List<Integer> buffers = new ArrayList<>();
    private final List<Integer> vaos = new ArrayList<>();
    private boolean closed;

    public Gl33RenderDevice(GlCapabilities caps) {
        this.caps = caps;
    }

    /** Build from the currently bound GL context. Requires GL.createCapabilities() first. */
    public static Gl33RenderDevice probe() {
        org.lwjgl.opengl.GLCapabilities gl = GL.getCapabilities();
        if (gl == null) throw new IllegalStateException("no current GL context (call GL.createCapabilities)");
        String version = GL11.glGetString(GL11.GL_VERSION);
        boolean multi = gl.OpenGL43;
        boolean indirect = gl.OpenGL40 || multi;
        boolean storage = gl.OpenGL44;
        return new Gl33RenderDevice(new GlCapabilities(version, multi, indirect, storage, storage));
    }

    @Override public GlCapabilities capabilities() { return caps; }

    // ---- buffers -------------------------------------------------------

    @Override public int createBuffer(int capacityBytes) {
        int id = GL33.glGenBuffers();
        GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, id);
        if (caps.bufferStorage()) {
            int flags = GL44.GL_MAP_READ_BIT | GL44.GL_MAP_WRITE_BIT
                    | GL44.GL_DYNAMIC_STORAGE_BIT
                    | (caps.persistentMapped() ? GL44.GL_MAP_PERSISTENT_BIT : 0);
            GL44.glBufferStorage(GL33.GL_ARRAY_BUFFER, capacityBytes, flags);
        } else {
            GL33.glBufferData(GL33.GL_ARRAY_BUFFER, capacityBytes, GL33.GL_DYNAMIC_DRAW);
        }
        buffers.add(id);
        return id;
    }

    @Override public void deleteBuffer(int bufferId) {
        GL33.glDeleteBuffers(bufferId);
        buffers.remove(Integer.valueOf(bufferId));
    }

    @Override public void orphanBuffer(int bufferId, int capacityBytes) {
        // Classic orphaning: GL33 re-allocation with null data detaches the
        // old storage from pending draws. bufferStorage can't reallocate,
        // so a persistent-mapped buffer must be unmapped first (RegionBuffer
        // does that) and here we swap to plain storage.
        GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, bufferId);
        GL33.glBufferData(GL33.GL_ARRAY_BUFFER, capacityBytes, GL33.GL_DYNAMIC_DRAW);
    }

    @Override public void bufferSubData(int bufferId, int offset, ByteBuffer data) {
        GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, bufferId);
        GL33.glBufferSubData(GL33.GL_ARRAY_BUFFER, offset, data);
    }

    @Override public ByteBuffer mapPersistent(int bufferId, int capacityBytes) {
        if (!caps.persistentMapped()) return null;
        GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, bufferId);
        return GL30.glMapBufferRange(GL33.GL_ARRAY_BUFFER, 0, capacityBytes,
                GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_WRITE_BIT);
    }

    @Override public void unmap(int bufferId) {
        GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, bufferId);
        GL30.glUnmapBuffer(GL33.GL_ARRAY_BUFFER);
    }

    // ---- vertex arrays ---------------------------------------------------

    @Override public int createVertexArray() {
        int id = GL33.glGenVertexArrays();
        vaos.add(id);
        return id;
    }

    @Override public void deleteVertexArray(int vaoId) {
        GL33.glDeleteVertexArrays(vaoId);
        vaos.remove(Integer.valueOf(vaoId));
    }

    @Override public void bindVertexArray(int vaoId) {
        GL33.glBindVertexArray(vaoId);
    }

    @Override public void bindElementBuffer(int bufferId) {
        GL33.glBindBuffer(GL33.GL_ELEMENT_ARRAY_BUFFER, bufferId);
    }

    @Override public void vertexAttrib(int index, int components, int glType, boolean normalized,
                                       int strideBytes, long offsetBytes, int divisor) {
        GL33.glEnableVertexAttribArray(index);
        GL33.glVertexAttribPointer(index, components, glType, normalized, strideBytes, offsetBytes);
        if (divisor != 0) GL33.glVertexAttribDivisor(index, divisor);
    }

    @Override public void vertexAttribI(int index, int components, int glType,
                                        int strideBytes, long offsetBytes) {
        GL33.glEnableVertexAttribArray(index);
        GL33.glVertexAttribIPointer(index, components, glType, strideBytes, offsetBytes);
    }

    // ---- draw --------------------------------------------------------------

    @Override
    public void multiDrawElementsBaseVertex(int drawCount, int[] elementCounts,
                                            int[] baseVertices, int[] elementOffsets) {
        // PRIMARY path (Sodium-style CPU triplets): ONE native call.
        // LWJGL binding (GL32, 3.3.3): glMultiDrawElementsBaseVertex(mode,
        //   IntBuffer count, int type, PointerBuffer indices, IntBuffer basevertex)
        // drawcount derives from buffer remaining(); indices is a PointerBuffer
        // of BYTE offsets (firstIndex * sizeof(uint)).
        // Package note: PointerBuffer is org.lwjgl.PointerBuffer in LWJGL
        // 3.3.3 (verified in the shipped jar; org.lwjgl.system.PointerBuffer
        // does not exist — that wrong import caused CI runs 52465427497/
        // 52465700480 failures). Architect added explicit org.lwjgl:lwjgl:3.3.3
        // (commit 6328959) so the class resolves on the compile classpath.
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer counts = stack.mallocInt(drawCount).put(elementCounts, 0, drawCount).flip();
            PointerBuffer offsets = stack.mallocPointer(drawCount);
            for (int i = 0; i < drawCount; i++) offsets.put(i, (long) elementOffsets[i] * 4L);
            offsets.rewind();
            IntBuffer bases = stack.mallocInt(drawCount).put(baseVertices, 0, drawCount).flip();
            GL32.glMultiDrawElementsBaseVertex(GL11.GL_TRIANGLES, counts, GL11.GL_UNSIGNED_INT,
                    offsets, bases);
        }
    }

    @Override
    public void multiDrawElementsIndirect(int indirectBufferId, long indirectOffset, int drawCount) {
        GL33.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, indirectBufferId);
        if (caps.multiDrawIndirect()) {
            GL43.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT,
                    indirectOffset, drawCount, IndirectDrawCommand.SIZE_BYTES);
        } else if (caps.indirectDraw()) {
            for (int i = 0; i < drawCount; i++) {
                GL40.glDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT,
                        indirectOffset + (long) i * IndirectDrawCommand.SIZE_BYTES);
            }
        } else {
            // Last resort: read commands back is impossible without a map on
            // 3.3 dynamic buffers — callers on this path use drawElements
            // directly per entry. Fail loudly instead of drawing garbage.
            throw new IllegalStateException(
                    "no indirect-draw support in this GL context; use drawElements per entry");
        }
        GL33.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
    }

    @Override
    public void drawElements(int indexCount, int indexOffsetBytes, int baseVertex) {
        GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, indexCount, GL11.GL_UNSIGNED_INT,
                indexOffsetBytes, baseVertex);
    }

    // ---- lifecycle ---------------------------------------------------------

    @Override public void close() {
        if (closed) return;
        closed = true;
        for (int id : buffers) GL33.glDeleteBuffers(id);
        for (int id : vaos) GL33.glDeleteVertexArrays(id);
        buffers.clear();
        vaos.clear();
    }
}
