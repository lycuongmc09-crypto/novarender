package com.novarender.mesh;

import java.util.EnumMap;
import java.util.Map;

/**
 * Finished mesh for one 16x16x16 section: exactly one {@link LayerMesh} per
 * {@link RenderLayer}. Immutable by convention after the builder hands it
 * off (layer buffers are filled only during the build).
 */
public final class SectionMesh {
    private final SectionPos origin;
    private final EnumMap<RenderLayer, LayerMesh> layers;

    public SectionMesh(SectionPos origin, Map<RenderLayer, LayerMesh> layersByLayer) {
        this.origin = origin;
        this.layers = new EnumMap<>(RenderLayer.class);
        for (RenderLayer layer : RenderLayer.values()) {
            LayerMesh mesh = layersByLayer.get(layer);
            layers.put(layer, mesh != null ? mesh : new LayerMesh());
        }
    }

    public SectionPos origin() { return origin; }

    public LayerMesh layer(RenderLayer layer) { return layers.get(layer); }

    public boolean isEmpty() {
        for (LayerMesh mesh : layers.values()) if (!mesh.isEmpty()) return false;
        return true;
    }

    public int totalVertices() {
        int n = 0;
        for (LayerMesh mesh : layers.values()) n += mesh.vertexCount();
        return n;
    }

    public int totalQuads() {
        int n = 0;
        for (LayerMesh mesh : layers.values()) n += mesh.quadCount();
        return n;
    }

    public long totalBytes() {
        long n = 0;
        for (LayerMesh mesh : layers.values()) n += mesh.byteSize();
        return n;
    }
}
