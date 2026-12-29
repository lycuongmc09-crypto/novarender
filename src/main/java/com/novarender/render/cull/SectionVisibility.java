package com.novarender.render.cull;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Sodium-style occlusion culling: breadth-first flood fill over the section
 * grid starting at the camera section.
 *
 * <p>Propagation rule: visibility spreads from a section to a face-neighbour
 * only across a face that is <b>not fully opaque</b> — i.e. there exists at
 * least one voxel pair across the shared face where both voxels are
 * non-opaque (air / transparent). If every one of the {@code sectionSize^2}
 * voxel pairs has an opaque voxel on at least one side, the face is sealed
 * and visibility does not cross it.</p>
 *
 * <p>Two-state BFS (this is what makes a solid wall render while the section
 * behind it is culled):</p>
 * <ul>
 *   <li><b>VISITED</b> — visible <i>and</i> propagates to neighbours. The
 *       camera section, and any section reached through an open face.</li>
 *   <li><b>VISIBLE_ONLY</b> — visible but does <i>not</i> propagate. A section
 *       face-adjacent to a visited section across a sealed face (the wall
 *       itself). It may later be upgraded to VISITED if an open path to it
 *       is found from another visited section.</li>
 * </ul>
 *
 * <p>A candidate section still in neither state after the BFS is occluded:
 * every path from the camera crosses a sealed face. Graze/detour paths
 * (around a wall, through a glass pane, up and over) are found naturally
 * because the fill is a full flood fill, not a raycast.</p>
 *
 * <p>Cost: O(reached sections × 6 × sectionSize²) worst case, with early
 * exit on the first open voxel pair per face and per-face memoisation for
 * the duration of one {@link #compute} call. Intended to run once per
 * frame (or when the camera changes section) over the loaded candidate set,
 * off the render thread if the set is large.</p>
 */
public final class SectionVisibility {

    private enum State {VISIBLE_ONLY, VISITED}

    private final VoxelAccess voxels;
    private final int sectionSize;

    /**
     * @param voxels      block opacity queries (world coords)
     * @param sectionSize blocks per section edge (16 for vanilla sections)
     */
    public SectionVisibility(VoxelAccess voxels, int sectionSize) {
        if (voxels == null) {
            throw new IllegalArgumentException("voxels must not be null");
        }
        if (sectionSize <= 0) {
            throw new IllegalArgumentException("sectionSize must be > 0, got " + sectionSize);
        }
        this.voxels = voxels;
        this.sectionSize = sectionSize;
    }

    public VoxelAccess voxels() {
        return voxels;
    }

    public int sectionSize() {
        return sectionSize;
    }

    /**
     * Compute section visibility from the camera section over a candidate set.
     *
     * @param candidates     sections to evaluate (typically all loaded/meshed
     *                       sections in range). Traversal never enters a
     *                       non-candidate section.
     * @param cameraSection  section containing the camera. Always visible and
     *                       always a propagation source, even if not in
     *                       {@code candidates} (e.g. the camera sits in an
     *                       unmeshed section).
     */
    public VisibilityResult compute(Collection<SectionPos> candidates, SectionPos cameraSection) {
        Set<SectionPos> candidateSet = new HashSet<>(candidates);
        Map<SectionPos, State> state = new HashMap<>();
        // Per-run face-openness memo: section -> per-direction results.
        Map<SectionPos, FaceCache> faceCache = new HashMap<>();

        Deque<SectionPos> queue = new ArrayDeque<>();
        state.put(cameraSection, State.VISITED);
        queue.add(cameraSection);

        while (!queue.isEmpty()) {
            SectionPos cur = queue.poll();
            for (int dir = 0; dir < 6; dir++) {
                SectionPos next = cur.neighbor(dir);
                if (!candidateSet.contains(next)) {
                    continue;
                }
                if (state.get(next) == State.VISITED) {
                    continue;
                }
                boolean open = faceOpen(cur, dir, faceCache);
                if (open) {
                    state.put(next, State.VISITED);
                    queue.add(next);
                } else if (!state.containsKey(next)) {
                    // Sealed face: the neighbour itself can be seen (its
                    // front surface), but sight does not pass through it.
                    state.put(next, State.VISIBLE_ONLY);
                }
            }
        }

        Set<SectionPos> visible = new HashSet<>(state.keySet());
        visible.retainAll(candidateSet);
        if (candidateSet.contains(cameraSection)) {
            visible.add(cameraSection);
        }
        return new VisibilityResult(candidateSet, visible);
    }

    /** Per-direction memo for one compute() run. */
    private static final class FaceCache {
        final boolean[] open = new boolean[6];
        final boolean[] computed = new boolean[6];
    }

    private boolean faceOpen(SectionPos from, int dir, Map<SectionPos, FaceCache> cache) {
        FaceCache fc = cache.computeIfAbsent(from, k -> new FaceCache());
        if (!fc.computed[dir]) {
            fc.open[dir] = isFaceOpen(from, from.neighbor(dir));
            fc.computed[dir] = true;
        }
        return fc.open[dir];
    }

    /**
     * Is the shared face between two face-adjacent sections open? True iff
     * at least one voxel pair across the face has both voxels non-opaque.
     * Non-adjacent sections return false.
     */
    public boolean isFaceOpen(SectionPos a, SectionPos b) {
        int dir = a.directionTo(b);
        if (dir < 0) {
            return false;
        }
        int s = sectionSize;
        int ax = a.x() * s, ay = a.y() * s, az = a.z() * s;
        int bx = b.x() * s, by = b.y() * s, bz = b.z() * s;
        // Iterate the s*s voxel pairs across the shared face.
        for (int u = 0; u < s; u++) {
            for (int v = 0; v < s; v++) {
                int aX, aY, aZ, bX, bY, bZ;
                switch (dir) {
                    case SectionPos.DIR_EAST -> { // a at +X face, b at -X face
                        aX = ax + s - 1; aY = ay + u; aZ = az + v;
                        bX = bx; bY = by + u; bZ = bz + v;
                    }
                    case SectionPos.DIR_WEST -> {
                        aX = ax; aY = ay + u; aZ = az + v;
                        bX = bx + s - 1; bY = by + u; bZ = bz + v;
                    }
                    case SectionPos.DIR_UP -> {
                        aX = ax + u; aY = ay + s - 1; aZ = az + v;
                        bX = bx + u; bY = by; bZ = bz + v;
                    }
                    case SectionPos.DIR_DOWN -> {
                        aX = ax + u; aY = ay; aZ = az + v;
                        bX = bx + u; bY = by + s - 1; bZ = bz + v;
                    }
                    case SectionPos.DIR_SOUTH -> {
                        aX = ax + u; aY = ay + v; aZ = az + s - 1;
                        bX = bx + u; bY = by + v; bZ = bz;
                    }
                    default -> { // DIR_NORTH
                        aX = ax + u; aY = ay + v; aZ = az;
                        bX = bx + u; bY = by + v; bZ = bz + s - 1;
                    }
                }
                if (!voxels.isOpaque(aX, aY, aZ) && !voxels.isOpaque(bX, bY, bZ)) {
                    return true;
                }
            }
        }
        return false;
    }
}
