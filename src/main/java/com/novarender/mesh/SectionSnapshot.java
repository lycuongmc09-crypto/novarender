package com.novarender.mesh;

/**
 * Immutable 18^3 snapshot (section 16^3 + 1-block halo) of block info and
 * light. Snapshot once on the sampler's thread, then mesh on any worker:
 * the builder reads only this array, so a chunk mutating mid-build cannot
 * tear the mesh, and no Minecraft types are touched off-thread.
 *
 * <p>Index layout: halo coordinate {@code h = local + 1} in 0..17,
 * {@code index = h + 18 * (hy + 18 * hz)}.
 */
public final class SectionSnapshot {
    public static final int HALO = 1;
    public static final int SIZE = 16 + 2 * HALO; // 18
    public static final int CELLS = SIZE * SIZE * SIZE;

    private final MeshBlockInfo[] infos;
    private final int[] lights;

    public SectionSnapshot(MeshBlockInfo[] infosByHaloIndex, int[] lightsByHaloIndex) {
        if (infosByHaloIndex.length != CELLS || lightsByHaloIndex.length != CELLS) {
            throw new IllegalArgumentException("snapshot arrays must have " + CELLS + " cells");
        }
        this.infos = infosByHaloIndex;
        this.lights = lightsByHaloIndex;
    }

    public static SectionSnapshot capture(SectionSampler sampler) {
        MeshBlockInfo[] infos = new MeshBlockInfo[CELLS];
        int[] lights = new int[CELLS];
        for (int z = -HALO; z < 16 + HALO; z++) {
            for (int y = -HALO; y < 16 + HALO; y++) {
                for (int x = -HALO; x < 16 + HALO; x++) {
                    int i = index(x, y, z);
                    MeshBlockInfo info = sampler.infoAt(x, y, z);
                    infos[i] = info != null ? info : MeshBlockInfo.AIR;
                    lights[i] = sampler.lightAt(x, y, z) & 0xFF;
                }
            }
        }
        return new SectionSnapshot(infos, lights);
    }

    public static int index(int localX, int localY, int localZ) {
        int hx = localX + HALO, hy = localY + HALO, hz = localZ + HALO;
        return hx + SIZE * (hy + SIZE * hz);
    }

    /** Local coords must be in -1..16 (halo inclusive). */
    public MeshBlockInfo infoAt(int localX, int localY, int localZ) {
        return infos[index(localX, localY, localZ)];
    }

    public int lightAt(int localX, int localY, int localZ) {
        return lights[index(localX, localY, localZ)];
    }

    public boolean opaqueAt(int localX, int localY, int localZ) {
        MeshBlockInfo info = infos[index(localX, localY, localZ)];
        return info.opaque && !info.air;
    }
}
