package com.novarender.render.cull;

/**
 * Tunables for the culling pipeline.
 *
 * <ul>
 *   <li>{@code sectionSize} — blocks per section edge (vanilla: 16).</li>
 *   <li>{@code maxVisibleDistanceBlocks} — sections whose closest point to
 *       the camera is farther than this are not rendered (distance culling).
 *       Typically {@code renderDistanceChunks * 16}.</li>
 *   <li>{@code keepDistanceBlocks} — section lifetime horizon: a section may
 *       be unloaded only beyond this distance. Must be
 *       {@code >= maxVisibleDistanceBlocks}; the gap is hysteresis so
 *       sections near the edge do not load/unload every frame while moving.</li>
 *   <li>{@code frustumEnabled} / {@code occlusionEnabled} — kill switches.
 *       Disabling occlusion makes {@link CullDecider} skip the occlusion
 *       check entirely (frustum + distance still apply).</li>
 * </ul>
 */
public record CullingConfig(int sectionSize,
                            double maxVisibleDistanceBlocks,
                            double keepDistanceBlocks,
                            boolean frustumEnabled,
                            boolean occlusionEnabled) {

    public CullingConfig {
        if (sectionSize <= 0) {
            throw new IllegalArgumentException("sectionSize must be > 0, got " + sectionSize);
        }
        if (!(maxVisibleDistanceBlocks > 0)) {
            throw new IllegalArgumentException(
                    "maxVisibleDistanceBlocks must be > 0, got " + maxVisibleDistanceBlocks);
        }
        if (keepDistanceBlocks < maxVisibleDistanceBlocks) {
            throw new IllegalArgumentException("keepDistanceBlocks (" + keepDistanceBlocks
                    + ") must be >= maxVisibleDistanceBlocks (" + maxVisibleDistanceBlocks + ")");
        }
    }

    /** Vanilla-like defaults: 16-block sections, 12 chunks visible (192 blocks), keep to 14 chunks. */
    public static CullingConfig defaults() {
        return new CullingConfig(16, 192.0, 224.0, true, true);
    }

    /** Config with both spatial checks on, sized from a render distance in chunks. */
    public static CullingConfig forRenderDistanceChunks(int renderDistanceChunks, int sectionSize) {
        double visible = renderDistanceChunks * (double) sectionSize;
        return new CullingConfig(sectionSize, visible, visible + 2.0 * sectionSize, true, true);
    }

    public CullingConfig withOcclusion(boolean enabled) {
        return new CullingConfig(sectionSize, maxVisibleDistanceBlocks, keepDistanceBlocks,
                frustumEnabled, enabled);
    }

    public CullingConfig withFrustum(boolean enabled) {
        return new CullingConfig(sectionSize, maxVisibleDistanceBlocks, keepDistanceBlocks,
                enabled, occlusionEnabled);
    }
}
