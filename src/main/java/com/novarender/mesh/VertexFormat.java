package com.novarender.mesh;

/**
 * THE vertex format. Contract with the GL pipeline — change nothing here
 * without changing the VAO/shader setup to match.
 *
 * <p>Stride: 4 ints = 16 bytes per vertex. Upload the int arrays as-is
 * (little-endian wins; positions are section-local 0..16 as <em>integers</em>
 * so the shader can translate by the section origin and expand as float).
 *
 * <pre>
 * word 0 @ byte 0  posPacked
 *   bits  0..4   x (section-local, 0..16 — 5 bits leave room for merged edges)
 *   bits  5..9   y
 *   bits 10..14  z
 *   bits 15..17  FaceId ordinal
 *   bits 18..19  RenderLayer ordinal
 *   bits 20..31  reserved (must be 0)
 *
 * word 1 @ byte 4  uvPacked — final atlas UV, unsigned fixed point 0..65535
 *   bits  0..15  u = round(atlasU * 65535)
 *   bits 16..31  v = round(atlasV * 65535)
 *
 * word 2 @ byte 8  colorPacked — per-face tint, RGB
 *   bits  0..7   r    8..15 g    16..23 b    24..31 a (=255)
 *
 * word 3 @ byte 12 lightPacked
 *   bits  0..7   block light 0..15 (byte for shader convenience)
 *   bits  8..15  sky light 0..15
 *   bits 16..23  AO alpha 0..255 (levels 0..3 -> 115/166/217/255)
 *   bits 24..31  face shade 0..255 (directional multiplier, vanilla constants)
 *
 * indices: uint32 (glDrawElements GL_UNSIGNED_INT), 6 per quad, CCW from
 * outside. Quad diagonal is flipped when that improves AO interpolation.
 * </pre>
 */
public final class VertexFormat {
    public static final int STRIDE_INTS = 4;
    public static final int STRIDE_BYTES = STRIDE_INTS * 4;
    public static final int OFFSET_POS = 0;
    public static final int OFFSET_UV = 4;
    public static final int OFFSET_COLOR = 8;
    public static final int OFFSET_LIGHT = 12;

    /** AO level (0 = fully occluded .. 3 = fully open) -> alpha byte. */
    public static final int[] AO_ALPHA = {115, 166, 217, 255};

    private VertexFormat() {}

    public static int packPos(int x, int y, int z, FaceId face, RenderLayer layer) {
        return (x & 31) | ((y & 31) << 5) | ((z & 31) << 10)
                | (face.ordinal() << 15) | (layer.ordinal() << 18);
    }

    public static int xOf(int posPacked) { return posPacked & 31; }
    public static int yOf(int posPacked) { return (posPacked >> 5) & 31; }
    public static int zOf(int posPacked) { return (posPacked >> 10) & 31; }
    public static FaceId faceOf(int posPacked) { return FaceId.values()[(posPacked >> 15) & 7]; }
    public static RenderLayer layerOf(int posPacked) { return RenderLayer.values()[(posPacked >> 18) & 3]; }

    public static int packUv(float atlasU, float atlasV) {
        return quantize(atlasU) | (quantize(atlasV) << 16);
    }

    public static int uOf(int uvPacked) { return uvPacked & 0xFFFF; }
    public static int vOf(int uvPacked) { return (uvPacked >> 16) & 0xFFFF; }

    public static int packColor(int rgb) {
        return (rgb & 0xFFFFFF) | (0xFF << 24);
    }

    public static int packLight(int blockLight, int skyLight, int aoLevel, int faceShade255) {
        int ao = AO_ALPHA[Math.max(0, Math.min(3, aoLevel))];
        return (blockLight & 0xFF) | ((skyLight & 0xFF) << 8)
                | (ao << 16) | ((faceShade255 & 0xFF) << 24);
    }

    public static int blockLightOf(int lightPacked) { return lightPacked & 0xFF; }
    public static int skyLightOf(int lightPacked) { return (lightPacked >> 8) & 0xFF; }
    public static int aoOf(int lightPacked) { return (lightPacked >> 16) & 0xFF; }
    public static int shadeOf(int lightPacked) { return (lightPacked >> 24) & 0xFF; }

    private static int quantize(float v) {
        int q = Math.round(v * 65535f);
        return q < 0 ? 0 : Math.min(q, 65535);
    }
}
