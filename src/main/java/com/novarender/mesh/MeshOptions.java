package com.novarender.mesh;

/**
 * Build switches. Defaults are the shipping configuration; the exact
 * per-face path ({@code greedyMerge=false}) exists for debugging and for
 * future greedy-AO work, at ~3-6x the vertex count on homogeneous terrain.
 */
public record MeshOptions(boolean greedyMerge, boolean ambientOcclusion, boolean faceShade) {
    public static final MeshOptions DEFAULT = new MeshOptions(true, true, true);
    public static final MeshOptions EXACT_FACES = new MeshOptions(false, true, true);
    public static final MeshOptions NO_AO = new MeshOptions(true, false, true);
}
