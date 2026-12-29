package com.novarender.render.gl;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Headless {@link RenderDevice}: records every call, keeps uploaded bytes in
 * memory, and resolves multi-draw-indirect into the per-draw command list a
 * real device would execute. This is what makes allocator/batch logic
 * testable without a GL context. Never touches GL.
 */
public final class FakeRenderDevice implements RenderDevice {

    /** One resolved draw (after indirect fallback expansion). */
    public record RecordedDraw(int indexCount, int firstIndex, int baseVertex) {}

    private final GlCapabilities caps;
    private final Map<Integer, byte[]> buffers = new HashMap<>();
    private final List<RecordedDraw> draws = new ArrayList<>();
    private int nextId = 1;
    private int boundVao;
    private int orphanCount;
    private int subDataCalls;

    public FakeRenderDevice() { this(GlCapabilities.headless()); }

    public FakeRenderDevice(GlCapabilities caps) { this.caps = caps; }

    @Override public GlCapabilities capabilities() { return caps; }

    @Override public int createBuffer(int capacityBytes) {
        int id = nextId++;
        buffers.put(id, new byte[capacityBytes]);
        return id;
    }

    @Override public void deleteBuffer(int bufferId) { buffers.remove(bufferId); }

    @Override public void orphanBuffer(int bufferId, int capacityBytes) {
        orphanCount++;
        buffers.put(bufferId, new byte[capacityBytes]);
    }

    @Override public void bufferSubData(int bufferId, int offset, ByteBuffer data) {
        subDataCalls++;
        byte[] target = buffers.get(bufferId);
        if (target == null) throw new IllegalStateException("unknown buffer " + bufferId);
        if (caps.persistentMapped()) { /* mapped writes bypass this path in RegionBuffer */ }
        int n = data.remaining();
        for (int i = 0; i < n; i++) target[offset + i] = data.get(data.position() + i);
    }

    @Override public ByteBuffer mapPersistent(int bufferId, int capacityBytes) {
        if (!caps.persistentMapped()) return null;
        byte[] target = buffers.get(bufferId);
        if (target == null) throw new IllegalStateException("unknown buffer " + bufferId);
        // Wrap the same backing array so RegionBuffer's direct writes are visible here.
        return ByteBuffer.wrap(target);
    }

    @Override public void unmap(int bufferId) { /* fake: nothing to flush */ }

    @Override public int createVertexArray() { return nextId++; }
    @Override public void deleteVertexArray(int vaoId) { /* recorded only */ }
    @Override public void bindVertexArray(int vaoId) { boundVao = vaoId; }
    @Override public void bindElementBuffer(int bufferId) { /* recorded only */ }

    @Override public void vertexAttrib(int index, int components, int glType, boolean normalized,
                                       int strideBytes, long offsetBytes, int divisor) { /* recorded only */ }

    @Override public void vertexAttribI(int index, int components, int glType,
                                        int strideBytes, long offsetBytes) { /* recorded only */ }

    @Override
    public void bufferSubDataInts(int bufferId, int offset, int[] data, int dataOffset, int count) {
        subDataCalls++;
        byte[] target = buffers.get(bufferId);
        if (target == null) throw new IllegalStateException("unknown buffer " + bufferId);
        for (int i = 0; i < count; i++) {
            int v = data[dataOffset + i];
            int o = offset + i * 4;
            target[o] = (byte) v; target[o + 1] = (byte) (v >>> 8);
            target[o + 2] = (byte) (v >>> 16); target[o + 3] = (byte) (v >>> 24);
        }
    }

    @Override
    public void multiDrawElementsBaseVertex(int drawCount, int[] elementCounts,
                                            int[] baseVertices, int[] elementOffsets) {
        for (int i = 0; i < drawCount; i++) {
            draws.add(new RecordedDraw(elementCounts[i], elementOffsets[i], baseVertices[i]));
        }
    }

    @Override
    public void multiDrawElementsIndirect(int indirectBufferId, long indirectOffset, int drawCount) {
        byte[] raw = buffers.get(indirectBufferId);
        if (raw == null) throw new IllegalStateException("unknown indirect buffer " + indirectBufferId);
        ByteBuffer view = ByteBuffer.wrap(raw);
        for (int i = 0; i < drawCount; i++) {
            IndirectDrawCommand cmd = IndirectDrawCommand.readFrom(view,
                    (int) indirectOffset + i * IndirectDrawCommand.SIZE_BYTES);
            draws.add(new RecordedDraw(cmd.indexCount(), cmd.firstIndex(), cmd.baseVertex()));
        }
    }

    @Override
    public void drawElements(int indexCount, int indexOffsetBytes, int baseVertex) {
        draws.add(new RecordedDraw(indexCount, indexOffsetBytes / 4, baseVertex));
    }

    @Override public void close() { buffers.clear(); draws.clear(); }

    // ---- test accessors -----------------------------------------------------

    public List<RecordedDraw> recordedDraws() { return List.copyOf(draws); }
    public void clearRecordedDraws() { draws.clear(); }
    public int orphanCount() { return orphanCount; }
    public int subDataCalls() { return subDataCalls; }
    public int boundVao() { return boundVao; }
    public byte[] bufferBytes(int bufferId) { return buffers.get(bufferId); }
}
