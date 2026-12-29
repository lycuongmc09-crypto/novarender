package com.novarender.mesh;

/**
 * Read-only view of the blocks a section mesh needs: the section itself
 * (local 0..15) plus a one-block halo (-1 and 16) for face culling and AO.
 *
 * <p>This is the ONLY interface Minecraft-dependent code has to implement.
 * The core builder compiles and runs standalone against {@link SectionSnapshot}
 * (see package docs for the Fabric adapter sketch), so the adapter belongs in
 * the mixin/integration package — <em>not</em> here.
 *
 * <p>Threading: sampler implementations are typically confined to the
 * Minecraft thread. Call {@link SectionSnapshot#capture(SectionSampler)} on
 * that thread (cheap: 18^3 = 5832 lookups), then build on a worker thread.
 * {@code infoAt} must return non-null, shared {@link MeshBlockInfo} instances
 * ({@link MeshBlockInfo#AIR} for air); {@code lightAt} must return a
 * {@link LightPack} value.
 */
public interface SectionSampler {
    MeshBlockInfo infoAt(int localX, int localY, int localZ);

    int lightAt(int localX, int localY, int localZ);
}
