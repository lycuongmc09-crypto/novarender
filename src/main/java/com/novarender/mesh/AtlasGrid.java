package com.novarender.mesh;

/**
 * Resolves a tile id to normalized atlas UVs on a square grid
 * ({@code tilesPerRow} x {@code tilesPerRow}, row 0 at the top — vanilla
 * sprite order). {@code v0} is the tile's bottom edge in GL texture space
 * (v=0 at the bottom), so {@code v0 < v1} always.
 *
 * <p>The builder, not the shader, does atlas math: vertex UVs are final
 * atlas UVs, which is what makes multi-block greedy quads sample correctly
 * (interpolating pre-fract()ed UVs across a merged quad would not wrap
 * per-tile). If the real atlas is rectangular or animated, the Fabric
 * adapter supplies its own resolver and passes a custom grid — tile ids
 * stay the same, only this mapping changes.
 */
public record AtlasGrid(int tilesPerRow) {
    public AtlasGrid {
        if (tilesPerRow < 1) throw new IllegalArgumentException("tilesPerRow >= 1 required");
    }

    public static AtlasGrid singleTile() { return new AtlasGrid(1); }

    public float u0(int tile) { return (tile % tilesPerRow) / (float) tilesPerRow; }
    public float u1(int tile) { return u0(tile) + 1f / tilesPerRow; }
    /** Bottom edge (GL v). Row 0 is the texture top, hence the inversion. */
    public float v0(int tile) {
        int row = tile / tilesPerRow;
        return 1f - (row + 1) / (float) tilesPerRow;
    }
    public float v1(int tile) { return v0(tile) + 1f / tilesPerRow; }
}
