package com.novarender.engine;

/**
 * Scheduling priority for a section build.
 * Lower compares first: visible sections before invisible ones,
 * then nearer sections before farther ones.
 *
 * @param visible    frustum-visible right now (from culling)
 * @param distanceSq squared distance from camera to the section, in blocks
 */
public record SectionPriority(boolean visible, double distanceSq) implements Comparable<SectionPriority> {
    public static SectionPriority visible(double distanceSq) {
        return new SectionPriority(true, distanceSq);
    }

    public static SectionPriority hidden(double distanceSq) {
        return new SectionPriority(false, distanceSq);
    }

    @Override
    public int compareTo(SectionPriority other) {
        int byVisibility = Boolean.compare(other.visible, visible); // visible first
        if (byVisibility != 0) return byVisibility;
        return Double.compare(distanceSq, other.distanceSq); // near first
    }
}
