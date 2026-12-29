package com.novarender.render.cull;

import java.util.HashSet;
import java.util.Set;

/**
 * Dependency-free headless test harness (no JUnit needed):
 * <pre>
 *   javac -d out $(find src -name '*.java')
 *   java  -cp out com.novarender.render.cull.CullSelfTest
 * </pre>
 * Exits non-zero on any failure. Proves in particular that a section hidden
 * behind a fully opaque wall section is occlusion-culled, while the wall
 * itself still renders and a detour around the wall restores visibility.
 */
public final class CullSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    private static void check(boolean cond, String label) {
        if (cond) {
            passed++;
            System.out.println("  PASS " + label);
        } else {
            failed++;
            System.out.println("  FAIL " + label);
        }
    }

    private static final int S = 16;
    private static final SectionPos S0 = new SectionPos(0, 0, 0); // camera section (air)
    private static final SectionPos S1 = new SectionPos(1, 0, 0); // wall section
    private static final SectionPos S2 = new SectionPos(2, 0, 0); // behind the wall

    /** Fully opaque section at sx=1 (all voxels), air everywhere else. */
    private static VoxelAccess solidWallWorld() {
        return (x, y, z) -> x >= S && x < 2 * S && y >= 0 && y < S && z >= 0 && z < S;
    }

    /** Wall with a 1-voxel tunnel at (y=8,z=8) through section sx=1. */
    private static VoxelAccess tunnelWallWorld() {
        return (x, y, z) -> x >= S && x < 2 * S && y >= 0 && y < S && z >= 0 && z < S
                && !(y == 8 && z == 8);
    }

    public static void main(String[] args) {
        testFrustumIdentity();
        testFrustumPerspective();
        testFaceOpen();
        testHiddenBehindSolidWallIsCulled();
        testWallItselfIsVisible();
        testTunnelRestoresVisibility();
        testDetourAroundWallRestoresVisibility();
        testDistanceAndLifetime();
        testDeciderCombinesChecks();
        testSectionPosMath();

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.out.println("RESULT: FAIL");
            System.exit(1);
        }
        System.out.println("RESULT: OK");
    }

    // ------------------------------------------------------------------

    private static void testFrustumIdentity() {
        System.out.println("[frustum identity VP = clip cube [-1,1]^3]");
        float[] identity = new float[16];
        identity[0] = identity[5] = identity[10] = identity[15] = 1f;
        Frustum f = Frustum.fromViewProjection(identity);
        check(f.intersectsSection(new SectionPos(0, 0, 0), S),
                "section overlapping clip cube intersects");
        check(!f.intersectsSection(new SectionPos(10, 0, 0), S),
                "far +X section culled");
        check(!f.intersectsSection(new SectionPos(0, 0, -10), S),
                "far -Z section culled");
        check(f.intersectsAabb(-0.5, -0.5, -0.5, 0.5, 0.5, 0.5), "box inside frustum");
        check(!f.intersectsAabb(2, 2, 2, 3, 3, 3), "box fully outside frustum");
        check(f.intersectsSphere(0, 0, 0, 0.1), "sphere at origin intersects");
        check(!f.intersectsSphere(10, 0, 0, 0.5), "sphere far outside culled");
    }

    /** Column-major perspective matrix, camera looking down -Z, near=1 far=100, fov 90. */
    private static float[] perspectiveVp(double near, double far) {
        double f = 1.0; // 1/tan(45deg)
        double[][] rows = {
                {f, 0, 0, 0},
                {0, f, 0, 0},
                {0, 0, (far + near) / (near - far), 2 * far * near / (near - far)},
                {0, 0, -1, 0},
        };
        float[] m = new float[16];
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                m[col * 4 + row] = (float) rows[row][col];
            }
        }
        return m;
    }

    private static void testFrustumPerspective() {
        System.out.println("[frustum perspective looking -Z]");
        Frustum f = Frustum.fromViewProjection(perspectiveVp(1, 100));
        check(f.intersectsSection(new SectionPos(0, 0, -4), S),
                "section ahead (z -64..-48) visible");
        check(f.intersectsSection(new SectionPos(-1, -1, -2), S),
                "section ahead-left visible");
        check(!f.intersectsSection(new SectionPos(0, 0, 4), S),
                "section behind camera culled");
        check(!f.intersectsSection(new SectionPos(0, 0, -20), S),
                "section beyond far plane (z=-320) culled");
        check(!f.intersectsSection(new SectionPos(20, 0, -4), S),
                "section far off to the side culled");
    }

    private static void testFaceOpen() {
        System.out.println("[face openness]");
        SectionVisibility vis = new SectionVisibility(solidWallWorld(), S);
        check(!vis.isFaceOpen(S0, S1), "camera->solid wall face sealed");
        check(!vis.isFaceOpen(S1, S2), "solid wall->behind face sealed");

        SectionVisibility open = new SectionVisibility(VoxelAccess.empty(), S);
        check(open.isFaceOpen(S0, S1), "air->air face open");

        SectionVisibility tunnel = new SectionVisibility(tunnelWallWorld(), S);
        check(tunnel.isFaceOpen(S0, S1), "tunnel through wall opens the face");
        check(!tunnel.isFaceOpen(S0, S2), "non-adjacent sections never open");
    }

    private static void testHiddenBehindSolidWallIsCulled() {
        System.out.println("[occlusion: hidden behind solid wall]");
        SectionVisibility vis = new SectionVisibility(solidWallWorld(), S);
        VisibilityResult r = vis.compute(Set.of(S0, S1, S2), S0);
        check(r.isVisible(S0), "camera section visible");
        check(!r.isVisible(S2), "section behind solid wall NOT visible");
        check(r.isOccluded(S2), "section behind solid wall isOccluded");
        check(r.occludedCount() == 1, "exactly one occluded section, got " + r.occludedCount());
        check(!r.isOccluded(S1), "wall section not occluded");
        check(!r.isOccluded(new SectionPos(9, 9, 9)), "unknown section never occluded");
    }

    private static void testWallItselfIsVisible() {
        System.out.println("[occlusion: the wall itself still renders]");
        SectionVisibility vis = new SectionVisibility(solidWallWorld(), S);
        VisibilityResult r = vis.compute(Set.of(S0, S1, S2), S0);
        check(r.isVisible(S1), "solid wall section visible (front faces seen)");
    }

    private static void testTunnelRestoresVisibility() {
        System.out.println("[occlusion: transparent tunnel through wall]");
        SectionVisibility vis = new SectionVisibility(tunnelWallWorld(), S);
        VisibilityResult r = vis.compute(Set.of(S0, S1, S2), S0);
        check(r.isVisible(S1), "wall with tunnel visible");
        check(r.isVisible(S2), "section behind tunnelled wall visible");
        check(r.occludedCount() == 0, "nothing occluded through tunnel");
    }

    private static void testDetourAroundWallRestoresVisibility() {
        System.out.println("[occlusion: BFS detour above the wall]");
        SectionVisibility vis = new SectionVisibility(solidWallWorld(), S);
        Set<SectionPos> candidates = new HashSet<>(Set.of(
                S0, S1, S2,
                new SectionPos(0, 1, 0), new SectionPos(1, 1, 0), new SectionPos(2, 1, 0)));
        VisibilityResult r = vis.compute(candidates, S0);
        check(r.isVisible(S2), "hidden section visible via detour over the wall");
        check(r.isVisible(new SectionPos(1, 1, 0)), "above-wall section visible");
    }

    private static void testDistanceAndLifetime() {
        System.out.println("[distance + lifetime policy]");
        CullDecider decider = new CullDecider(new CullingConfig(S, 32.0, 48.0, false, false));
        check(decider.decide(S0, 0, 0, 0, null, null) == CullDecider.Decision.VISIBLE,
                "camera section visible (distance 0)");
        check(decider.decide(new SectionPos(2, 0, 0), 0, 0, 0, null, null)
                        == CullDecider.Decision.VISIBLE,
                "closest point at exactly max distance still visible");
        check(decider.decide(new SectionPos(3, 0, 0), 0, 0, 0, null, null)
                        == CullDecider.Decision.CULL_DISTANCE,
                "beyond visible distance culled");
        check(decider.isWithinLifetime(new SectionPos(3, 0, 0), 0, 0, 0),
                "hysteresis: distance-culled but still within lifetime (kept loaded)");
        check(!decider.isWithinLifetime(new SectionPos(10, 0, 0), 0, 0, 0),
                "far section beyond keep distance: may unload");
        double d = CullDecider.distanceToSection(new SectionPos(1, 0, 0), S, 0, 0, 0);
        check(Math.abs(d - 16.0) < 1e-9, "closest-point distance to neighbour section = 16, got " + d);
        check(CullDecider.distanceToSection(S0, S, 5, 5, 5) == 0.0,
                "camera inside section -> distance 0");
    }

    private static void testDeciderCombinesChecks() {
        System.out.println("[decider combined]");
        SectionVisibility vis = new SectionVisibility(solidWallWorld(), S);
        VisibilityResult r = vis.compute(Set.of(S0, S1, S2), S0);
        CullDecider decider = new CullDecider(new CullingConfig(S, 256.0, 288.0, true, true));

        float[] identity = new float[16];
        identity[0] = identity[5] = identity[10] = identity[15] = 1f;
        Frustum f = Frustum.fromViewProjection(identity);

        CullDecider.Decision combined = decider.decide(S2, 8, 8, 8, f, r);
        check(combined == CullDecider.Decision.CULL_OCCLUSION
                        || combined == CullDecider.Decision.CULL_FRUSTUM,
                "hidden section not VISIBLE (got " + combined + ")");

        CullDecider occOnly = new CullDecider(new CullingConfig(S, 256.0, 288.0, false, true));
        check(occOnly.decide(S2, 8, 8, 8, null, r) == CullDecider.Decision.CULL_OCCLUSION,
                "occlusion-only decider culls hidden section");
        check(occOnly.decide(S1, 8, 8, 8, null, r) == CullDecider.Decision.VISIBLE,
                "wall section renders through decider");
        check(occOnly.decide(S2, 8, 8, 8, null, null) == CullDecider.Decision.VISIBLE,
                "null visibility result -> occlusion check skipped, not culled");

        CullDecider disabled = new CullDecider(
                new CullingConfig(S, 256.0, 288.0, true, true).withOcclusion(false));
        check(disabled.decide(S2, 8, 8, 8, null, r) == CullDecider.Decision.VISIBLE,
                "occlusion disabled in config -> hidden section not occlusion-culled");
    }

    private static void testSectionPosMath() {
        System.out.println("[SectionPos math]");
        check(SectionPos.fromBlock(-1, -17, 15, S).equals(new SectionPos(-1, -2, 0)),
                "fromBlock floor-divides negatives");
        check(S0.neighbor(SectionPos.DIR_EAST).equals(S1), "neighbor east");
        check(S1.directionTo(S0) == SectionPos.DIR_WEST, "directionTo west");
        check(S0.directionTo(S2) == -1, "non-adjacent directionTo = -1");
    }
}
