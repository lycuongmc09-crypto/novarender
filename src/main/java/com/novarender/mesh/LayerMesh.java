package com.novarender.mesh;

/**
 * One layer's geometry: interleaved vertices ({@link VertexFormat}, stride
 * {@link VertexFormat#STRIDE_INTS}) plus uint32 indices. Empty layers are
 * normal (a stone-only section has no cutout/translucent mesh) — the GL
 * pipeline should skip zero-count draws.
 */
public final class LayerMesh {
    private final IntVec vertices = new IntVec();
    private final IntVec indices = new IntVec();

    public void addVertex(int posPacked, int uvPacked, int colorPacked, int lightPacked) {
        vertices.add(posPacked);
        vertices.add(uvPacked);
        vertices.add(colorPacked);
        vertices.add(lightPacked);
    }

    public void addIndex(int index) { indices.add(index); }

    public int vertexCount() { return vertices.size() / VertexFormat.STRIDE_INTS; }
    public int indexCount() { return indices.size(); }
    public int quadCount() { return indices.size() / 6; }
    public boolean isEmpty() { return indices.isEmpty(); }

    /** Trimmed vertex words (length = vertexCount * 4). */
    public int[] vertexArray() { return vertices.toArray(); }
    /** Trimmed uint32 indices (length = indexCount). */
    public int[] indexArray() { return indices.toArray(); }

    public long byteSize() {
        return (long) vertices.size() * 4 + (long) indices.size() * 4;
    }
}
