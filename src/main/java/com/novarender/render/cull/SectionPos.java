package com.novarender.render.cull;

/**
 * Integer section (chunk-section) coordinates. A section is an axis-aligned
 * cube of {@code sectionSize}^3 blocks (16 in vanilla). Section coords are
 * block coords floor-divided by the section size, so they work for negative
 * coordinates too.
 */
public record SectionPos(int x, int y, int z) {

    /** Face-neighbour direction indices used by {@link #neighbor(int)}. */
    public static final int DIR_EAST = 0;   // +X
    public static final int DIR_WEST = 1;   // -X
    public static final int DIR_UP = 2;     // +Y
    public static final int DIR_DOWN = 3;   // -Y
    public static final int DIR_SOUTH = 4;  // +Z
    public static final int DIR_NORTH = 5;  // -Z

    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};

    /** Section containing the given block position. */
    public static SectionPos fromBlock(int blockX, int blockY, int blockZ, int sectionSize) {
        if (sectionSize <= 0) {
            throw new IllegalArgumentException("sectionSize must be > 0, got " + sectionSize);
        }
        return new SectionPos(Math.floorDiv(blockX, sectionSize),
                Math.floorDiv(blockY, sectionSize),
                Math.floorDiv(blockZ, sectionSize));
    }

    /** The face-adjacent section in direction {@code dir} (0..5, see DIR_*). */
    public SectionPos neighbor(int dir) {
        if (dir < 0 || dir > 5) {
            throw new IllegalArgumentException("dir must be 0..5, got " + dir);
        }
        return new SectionPos(x + DX[dir], y + DY[dir], z + DZ[dir]);
    }

    /** Direction index from this section to {@code other}, or -1 if not face-adjacent. */
    public int directionTo(SectionPos other) {
        int dx = other.x - x, dy = other.y - y, dz = other.z - z;
        if (dx == 1 && dy == 0 && dz == 0) return DIR_EAST;
        if (dx == -1 && dy == 0 && dz == 0) return DIR_WEST;
        if (dx == 0 && dy == 1 && dz == 0) return DIR_UP;
        if (dx == 0 && dy == -1 && dz == 0) return DIR_DOWN;
        if (dx == 0 && dy == 0 && dz == 1) return DIR_SOUTH;
        if (dx == 0 && dy == 0 && dz == -1) return DIR_NORTH;
        return -1;
    }

    /** Minimum block coordinate of this section along an axis (index 0=x,1=y,2=z). */
    public int minBlock(int axis, int sectionSize) {
        return (axis == 0 ? x : axis == 1 ? y : z) * sectionSize;
    }

    /** Centre of this section in block coordinates. */
    public double center(int axis, int sectionSize) {
        return minBlock(axis, sectionSize) + sectionSize * 0.5;
    }
}
