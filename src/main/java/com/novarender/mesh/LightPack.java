package com.novarender.mesh;

/**
 * Packed light value used by {@link SectionSampler}, {@link SectionSnapshot}
 * and greedy-merge keys: bits 0-3 = block light (0..15), bits 4-7 = sky
 * light (0..15), matching vanilla's combined nibble layout. The vertex
 * format ({@link VertexFormat}) widens these nibbles into full bytes.
 */
public final class LightPack {
    public static final int MAX = 15;
    public static final int FULL_SKY = pack(0, 15);
    public static final int DARK = 0;

    private LightPack() {}

    public static int pack(int blockLight, int skyLight) {
        return (clamp15(skyLight) << 4) | clamp15(blockLight);
    }

    public static int blockOf(int packed) { return packed & 0xF; }
    public static int skyOf(int packed) { return (packed >> 4) & 0xF; }

    private static int clamp15(int v) {
        return v < 0 ? 0 : Math.min(v, 15);
    }
}
