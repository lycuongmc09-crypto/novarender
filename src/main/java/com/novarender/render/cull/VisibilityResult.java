package com.novarender.render.cull;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Outcome of one {@link SectionVisibility#compute} run: which candidate
 * sections are visible from the camera section, and which are occluded.
 *
 * <p>A section is <b>visible</b> if it is the camera section, is reached
 * through an open (not fully opaque) face from a visible section, or is
 * face-adjacent to a visible section across a blocked face (e.g. the solid
 * wall itself — its front faces can be seen). A candidate section that is
 * not visible is <b>occluded</b>: it lies behind opaque geometry on every
 * path from the camera.</p>
 */
public final class VisibilityResult {

    private final Set<SectionPos> candidates;
    private final Set<SectionPos> visible;

    VisibilityResult(Set<SectionPos> candidates, Set<SectionPos> visible) {
        this.candidates = Collections.unmodifiableSet(new HashSet<>(candidates));
        this.visible = Collections.unmodifiableSet(new HashSet<>(visible));
    }

    /** Empty result: nothing computed (occlusion check disabled / not run). */
    public static VisibilityResult empty() {
        return new VisibilityResult(Set.of(), Set.of());
    }

    /** True if this section was part of the computed candidate set. */
    public boolean isCandidate(SectionPos section) {
        return candidates.contains(section);
    }

    /**
     * True if the section should be rendered w.r.t. occlusion.
     * Sections that were never candidates return false (not computed);
     * callers that did not run occlusion should not consult this result.
     */
    public boolean isVisible(SectionPos section) {
        return visible.contains(section);
    }

    /**
     * True if the section is a known candidate but hidden behind opaque
     * geometry from the camera section. Non-candidates are not "occluded",
     * they are simply unknown.
     */
    public boolean isOccluded(SectionPos section) {
        return candidates.contains(section) && !visible.contains(section);
    }

    public Set<SectionPos> visibleSections() {
        return visible;
    }

    public Set<SectionPos> candidateSections() {
        return candidates;
    }

    public int visibleCount() {
        return visible.size();
    }

    public int occludedCount() {
        int n = 0;
        for (SectionPos s : candidates) {
            if (!visible.contains(s)) {
                n++;
            }
        }
        return n;
    }
}
