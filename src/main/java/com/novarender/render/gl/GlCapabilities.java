package com.novarender.render.gl;

/**
 * Immutable snapshot of which GL features the live context actually has.
 * Drives every fallback decision in {@link Gl33RenderDevice} /
 * {@link RegionBuffer} so missing features degrade instead of crashing.
 *
 * @param glVersion driver-reported version string, e.g. "4.6.0 NVIDIA ..."
 * @param multiDrawIndirect true if glMultiDrawElementsIndirect exists
 *        (GL 4.3 core / ARB_multi_draw_indirect on a 3.3 context)
 * @param indirectDraw true if glDrawElementsIndirect exists
 *        (GL 4.0 core / ARB_draw_indirect)
 * @param bufferStorage true if glBufferStorage exists (GL 4.4 core)
 * @param persistentMapped true if we can map a buffer persistently
 *        (GL 4.4 core, requires bufferStorage)
 */
public record GlCapabilities(String glVersion,
                             boolean multiDrawIndirect,
                             boolean indirectDraw,
                             boolean bufferStorage,
                             boolean persistentMapped) {

    /** Baseline: GL 3.3 core only. Indirect + persistent paths all fall back. */
    public static GlCapabilities gl33CoreOnly(String version) {
        return new GlCapabilities(version, false, false, false, false);
    }

    /** Full path: everything preferred is available. */
    public static GlCapabilities full(String version) {
        return new GlCapabilities(version, true, true, true, true);
    }

    /** Headless / test: behaves like the full path, touches no GL. */
    public static GlCapabilities headless() {
        return full("headless (fake)").withVersion("headless (fake)");
    }

    public GlCapabilities withVersion(String v) {
        return new GlCapabilities(v, multiDrawIndirect, indirectDraw, bufferStorage, persistentMapped);
    }
}
