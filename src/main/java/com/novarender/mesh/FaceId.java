package com.novarender.mesh;

/**
 * The six block faces.
 *
 * <p>Axis convention: {@code 0=x, 1=y, 2=z}. For winding (CCW seen from
 * outside, so the geometric normal is {@code aAxis x bAxis}) see
 * {@link #aAxis}/{@link #bAxis}. UV axes ({@link #uAxis}/{@link #vAxis}) are
 * the conventional ones (side faces: u=horizontal tangent, v=vertical) and
 * may be the swapped pair; winding is independent of UV assignment.
 */
public enum FaceId {
    POS_X( 1, 0, 0, 0, 1, 2, 2, 1, 0.6f),
    NEG_X(-1, 0, 0, 0, 2, 1, 2, 1, 0.6f),
    POS_Y( 0, 1, 0, 1, 2, 0, 0, 2, 1.0f),
    NEG_Y( 0,-1, 0, 1, 0, 2, 0, 2, 0.5f),
    POS_Z( 0, 0, 1, 2, 0, 1, 0, 1, 0.8f),
    NEG_Z( 0, 0,-1, 2, 1, 0, 0, 1, 0.8f);

    public final int dx, dy, dz;
    /** Axis the normal lies on (0=x,1=y,2=z). */
    public final int normalAxis;
    /** Winding tangent axes: aAxis x bAxis == normal. */
    public final int aAxis, bAxis;
    /** UV axes: u grows along uAxis, v along vAxis. */
    public final int uAxis, vAxis;
    /** Vanilla-style directional shade multiplier, 0..1. */
    public final float faceShade;

    FaceId(int dx, int dy, int dz, int normalAxis, int aAxis, int bAxis,
           int uAxis, int vAxis, float faceShade) {
        this.dx = dx; this.dy = dy; this.dz = dz;
        this.normalAxis = normalAxis;
        this.aAxis = aAxis; this.bAxis = bAxis;
        this.uAxis = uAxis; this.vAxis = vAxis;
        this.faceShade = faceShade;
    }

    public FaceId opposite() {
        return switch (this) {
            case POS_X -> NEG_X; case NEG_X -> POS_X;
            case POS_Y -> NEG_Y; case NEG_Y -> POS_Y;
            case POS_Z -> NEG_Z; case NEG_Z -> POS_Z;
        };
    }

    /** Direction component along {@code axis} (0=x,1=y,2=z). */
    public int component(int axis) {
        return axis == 0 ? dx : axis == 1 ? dy : dz;
    }
}
