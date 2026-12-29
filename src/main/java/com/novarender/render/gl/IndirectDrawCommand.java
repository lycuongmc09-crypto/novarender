package com.novarender.render.gl;

import java.nio.ByteBuffer;

/**
 * One {@code DrawElementsIndirectCommand} (20 bytes, little-endian):
 * {@code uint count, uint instanceCount, uint firstIndex, int baseVertex,
 * uint baseInstance}. Chunk sections always use instanceCount=1,
 * baseInstance=0 — the value is in the format because the GPU struct is.
 */
public record IndirectDrawCommand(int indexCount, int firstIndex, int baseVertex) {

    public static final int SIZE_BYTES = 20;

    public void writeTo(ByteBuffer dst, int offset) {
        dst.putInt(offset, indexCount);
        dst.putInt(offset + 4, 1);          // instanceCount
        dst.putInt(offset + 8, firstIndex);
        dst.putInt(offset + 12, baseVertex);
        dst.putInt(offset + 16, 0);         // baseInstance
    }

    public static IndirectDrawCommand readFrom(ByteBuffer src, int offset) {
        return new IndirectDrawCommand(
                src.getInt(offset), src.getInt(offset + 8), src.getInt(offset + 12));
    }

    public static void writeAll(IndirectDrawCommand[] cmds, int count, ByteBuffer dst, int dstOffset) {
        for (int i = 0; i < count; i++) cmds[i].writeTo(dst, dstOffset + i * SIZE_BYTES);
    }
}
