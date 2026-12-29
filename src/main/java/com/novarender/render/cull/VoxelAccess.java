package com.novarender.render.cull;

/**
 * Minimal voxel query the culling algorithms need. Pure Java, no Minecraft
 * types, so the whole cull package is unit-testable headless.
 *
 * <p>Contract: {@code isOpaque(x,y,z)} returns true iff the block at those
 * block coordinates fully occludes light/view (an opaque cube). Air and
 * transparent blocks (glass, leaves-with-holes treated as transparent,
 * water, ...) return false. Non-existent / unloaded chunks should return
 * false unless the renderer knows they are solid; returning false makes
 * occlusion BFS treat them as open space, which errs toward rendering
 * (never toward holes).</p>
 */
@FunctionalInterface
public interface VoxelAccess {

    /** @return true if the voxel at block coords is fully opaque. */
    boolean isOpaque(int blockX, int blockY, int blockZ);

    /** Convenience: a world where nothing is opaque (occlusion disabled effectively). */
    static VoxelAccess empty() {
        return (x, y, z) -> false;
    }
}
