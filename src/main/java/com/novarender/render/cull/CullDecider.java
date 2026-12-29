package com.novarender.render.cull;

/**
 * Combines the three culling checks into one per-section decision for the
 * renderer, plus the section lifetime (keep/unload) policy.
 *
 * <p>Typical renderer integration, once per frame:</p>
 * <pre>{@code
 * Frustum frustum = Frustum.fromViewProjection(vpMatrixFloat16);
 * VisibilityResult vis = occlusionEnabled
 *         ? new SectionVisibility(voxelAccess, cfg.sectionSize())
 *                 .compute(loadedSections, cameraSection)
 *         : VisibilityResult.empty();
 * for (SectionPos s : loadedSections) {
 *     switch (decider.decide(s, camX, camY, camZ, frustum, vis)) {
 *         case VISIBLE -> renderSection(s);
 *         default -> skipSection(s); // culled this frame; mesh stays resident
 *     }
 *     if (!decider.isWithinLifetime(s, camX, camY, camZ)) {
 *         unloadSection(s); // beyond keep distance: may drop mesh/data
 *     }
 * }
 * }</pre>
 *
 * <p>Check order is distance → frustum → occlusion: cheapest first, and a
 * far section never pays for the other tests. {@code frustum} / {@code vis}
 * may be {@code null} (or empty) when the corresponding check is disabled
 * in the {@link CullingConfig}.</p>
 */
public final class CullDecider {

    /** Why a section is (not) drawn this frame. */
    public enum Decision {
        VISIBLE,
        CULL_DISTANCE,
        CULL_FRUSTUM,
        CULL_OCCLUSION
    }

    private final CullingConfig config;

    public CullDecider(CullingConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        this.config = config;
    }

    public CullingConfig config() {
        return config;
    }

    /**
     * Decide visibility of one section for this frame.
     *
     * @param section  section to test
     * @param camX     camera block position (exact, not section centre)
     * @param frustum  current frustum, or null to skip the frustum check
     * @param vis      occlusion result for this frame, or null/empty to skip.
     *                 Only honoured when occlusion is enabled in the config
     *                 and the section was a candidate in that computation;
     *                 unknown sections are never occlusion-culled.
     */
    public Decision decide(SectionPos section, double camX, double camY, double camZ,
                           Frustum frustum, VisibilityResult vis) {
        int s = config.sectionSize();

        if (distanceToSection(section, s, camX, camY, camZ) > config.maxVisibleDistanceBlocks()) {
            return Decision.CULL_DISTANCE;
        }
        if (config.frustumEnabled() && frustum != null
                && !frustum.intersectsSection(section, s)) {
            return Decision.CULL_FRUSTUM;
        }
        if (config.occlusionEnabled() && vis != null && vis.isOccluded(section)) {
            return Decision.CULL_OCCLUSION;
        }
        return Decision.VISIBLE;
    }

    /**
     * Section lifetime policy: sections inside the keep distance must stay
     * loaded (they may become visible next frame); beyond it the renderer
     * may unload mesh + section data. The hysteresis gap between
     * {@code maxVisibleDistanceBlocks} and {@code keepDistanceBlocks}
     * prevents load/unload thrash at the visibility edge.
     */
    public boolean isWithinLifetime(SectionPos section, double camX, double camY, double camZ) {
        return distanceToSection(section, config.sectionSize(), camX, camY, camZ)
                <= config.keepDistanceBlocks();
    }

    /**
     * Distance from a point to the closest point of a section's AABB
     * (0 if the point is inside the section). This is the correct metric
     * for distance culling: a 16³ section at the edge is visible if any
     * part of it is in range, unlike a centre-distance test which pops.
     */
    public static double distanceToSection(SectionPos section, int sectionSize,
                                           double x, double y, double z) {
        double minX = section.x() * (double) sectionSize;
        double minY = section.y() * (double) sectionSize;
        double minZ = section.z() * (double) sectionSize;
        double dx = axisGap(x, minX, minX + sectionSize);
        double dy = axisGap(y, minY, minY + sectionSize);
        double dz = axisGap(z, minZ, minZ + sectionSize);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double axisGap(double p, double min, double max) {
        if (p < min) {
            return min - p;
        }
        return p > max ? p - max : 0.0;
    }
}
