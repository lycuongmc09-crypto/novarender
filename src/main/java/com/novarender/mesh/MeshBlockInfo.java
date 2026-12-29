package com.novarender.mesh;

import java.util.Arrays;

/**
 * Immutable, registry-shared description of one block state as far as
 * meshing cares. Implementations of {@link SectionSampler} return shared
 * instances (one per distinct state id); the builder never mutates them.
 *
 * <p>Tiles and tints are per-face ({@link FaceId} ordinal order). A tile is
 * an opaque atlas index resolved by {@link AtlasGrid}; a tint is packed
 * {@code 0xRRGGBB} (biome/grass tinting is the sampler's job).
 *
 * <p>{@code materialId} only matters for translucent culling: two adjacent
 * translucent blocks with the same non-zero material id cull their shared
 * face (glass against glass). Use 0 when in doubt.
 */
public final class MeshBlockInfo {
    public static final MeshBlockInfo AIR =
            new MeshBlockInfo(true, true, RenderLayer.SOLID, 0, new int[6], solidTints(0xFFFFFF));

    public final boolean air;
    /** Fully opaque cube: culls neighbouring faces and occludes AO. */
    public final boolean opaque;
    public final RenderLayer layer;
    public final int materialId;
    private final int[] tiles;
    private final int[] tints;

    public MeshBlockInfo(boolean air, boolean opaque, RenderLayer layer, int materialId,
                         int[] tilesByFace, int[] tintsByFace) {
        if (tilesByFace.length != 6 || tintsByFace.length != 6) {
            throw new IllegalArgumentException("need 6 tile/tint entries (one per FaceId)");
        }
        this.air = air;
        this.opaque = opaque && !air;
        this.layer = layer;
        this.materialId = materialId;
        this.tiles = Arrays.copyOf(tilesByFace, 6);
        this.tints = Arrays.copyOf(tintsByFace, 6);
    }

    public int tileFor(FaceId face) { return tiles[face.ordinal()]; }
    public int tintFor(FaceId face) { return tints[face.ordinal()]; }

    // --- factories (most states are uniform cubes) ---------------------------

    public static MeshBlockInfo opaqueCube(int tile) {
        return new MeshBlockInfo(false, true, RenderLayer.SOLID, 0,
                filledTiles(tile), solidTints(0xFFFFFF));
    }

    public static MeshBlockInfo opaqueCube(int topTile, int bottomTile, int sideTile) {
        int[] t = filledTiles(sideTile);
        t[FaceId.POS_Y.ordinal()] = topTile;
        t[FaceId.NEG_Y.ordinal()] = bottomTile;
        return new MeshBlockInfo(false, true, RenderLayer.SOLID, 0, t, solidTints(0xFFFFFF));
    }

    public static MeshBlockInfo cutoutCube(int tile) {
        return new MeshBlockInfo(false, false, RenderLayer.CUTOUT, 0,
                filledTiles(tile), solidTints(0xFFFFFF));
    }

    public static MeshBlockInfo translucentCube(int tile, int materialId) {
        return new MeshBlockInfo(false, false, RenderLayer.TRANSLUCENT, materialId,
                filledTiles(tile), solidTints(0xFFFFFF));
    }

    /** Copy with a single tint applied to all faces (e.g. biome tint). */
    public MeshBlockInfo withTint(int rgb) {
        return new MeshBlockInfo(air, opaque, layer, materialId, tiles, solidTints(rgb));
    }

    private static int[] filledTiles(int tile) {
        int[] t = new int[6];
        Arrays.fill(t, tile);
        return t;
    }

    private static int[] solidTints(int rgb) {
        int[] t = new int[6];
        Arrays.fill(t, rgb);
        return t;
    }
}
