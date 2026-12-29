package com.novarender.mesh;

/**
 * Section coordinates (one section = 16x16x16 blocks). The mesh stores
 * section-local positions only; whoever uploads/translates uses
 * {@link #blockOriginX()} etc. to place the section in world space.
 */
public record SectionPos(int sectionX, int sectionY, int sectionZ) {
    public static SectionPos ofBlockCoords(int blockX, int blockY, int blockZ) {
        return new SectionPos(blockX >> 4, blockY >> 4, blockZ >> 4);
    }

    public int blockOriginX() { return sectionX << 4; }
    public int blockOriginY() { return sectionY << 4; }
    public int blockOriginZ() { return sectionZ << 4; }
}
