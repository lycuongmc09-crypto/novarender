package com.novarender.render.cull;

/**
 * View frustum as 6 planes extracted from a view-projection matrix
 * (Gribb &amp; Hartmann plane extraction).
 *
 * <p>Matrices are {@code float[16]} in <b>column-major</b> order — the layout
 * produced by JOML {@code Matrix4f.get(float[])} / {@code Matrix4f.get(Buffer)}
 * and by Minecraft's {@code Matrix4f}. So {@code m[col*4 + row]}.</p>
 *
 * <p>Depth convention: {@link #fromViewProjection(float[])} assumes the
 * OpenGL clip space {@code -w <= z <= w} (JOML {@code perspective(...)} RH,
 * which is what Minecraft's Matrix4f produces). If the renderer uses a
 * zero-to-one depth range instead (DirectX/Vulkan style {@code 0 <= z <= w}),
 * call {@link #fromViewProjection(float[], boolean)} with {@code true}.</p>
 *
 * <p>Planes are normalised so {@code (a,b,c)} is unit length; a point is
 * inside a plane when {@code a*x + b*y + c*z + d >= 0}.</p>
 */
public final class Frustum {

    public static final int LEFT = 0;
    public static final int RIGHT = 1;
    public static final int BOTTOM = 2;
    public static final int TOP = 3;
    public static final int NEAR = 4;
    public static final int FAR = 5;
    public static final int PLANE_COUNT = 6;

    /** planes[i] = {a,b,c,d} for plane i. */
    private final float[] planes = new float[PLANE_COUNT * 4];

    private Frustum() {
    }

    /** Extract frustum planes from a column-major view-projection matrix (OpenGL depth). */
    public static Frustum fromViewProjection(float[] vp) {
        return fromViewProjection(vp, false);
    }

    /**
     * @param zeroToOneDepth true if clip z range is {@code [0,w]} instead of {@code [-w,w]}.
     */
    public static Frustum fromViewProjection(float[] vp, boolean zeroToOneDepth) {
        if (vp == null || vp.length != 16) {
            throw new IllegalArgumentException(
                    "view-projection matrix must be float[16], got " + (vp == null ? "null" : vp.length));
        }
        Frustum f = new Frustum();
        // Row i of a column-major matrix: (m[i], m[4+i], m[8+i], m[12+i]).
        double[][] r = new double[4][4];
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                r[row][col] = vp[col * 4 + row];
            }
        }
        f.setPlane(LEFT, add(r[3], r[0]));
        f.setPlane(RIGHT, sub(r[3], r[0]));
        f.setPlane(BOTTOM, add(r[3], r[1]));
        f.setPlane(TOP, sub(r[3], r[1]));
        if (zeroToOneDepth) {
            // 0 <= z_clip: near = row2 ; z_clip <= w: far = row3 - row2
            f.setPlane(NEAR, r[2]);
            f.setPlane(FAR, sub(r[3], r[2]));
        } else {
            f.setPlane(NEAR, add(r[3], r[2]));
            f.setPlane(FAR, sub(r[3], r[2]));
        }
        return f;
    }

    private void setPlane(int index, double[] p) {
        double len = Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
        int o = index * 4;
        if (len < 1e-12) {
            // Degenerate plane (broken matrix): make it always-inside so we
            // never cull everything because of bad input.
            planes[o] = 0f; planes[o + 1] = 0f; planes[o + 2] = 0f; planes[o + 3] = 1f;
            return;
        }
        double inv = 1.0 / len;
        planes[o] = (float) (p[0] * inv);
        planes[o + 1] = (float) (p[1] * inv);
        planes[o + 2] = (float) (p[2] * inv);
        planes[o + 3] = (float) (p[3] * inv);
    }

    private static double[] add(double[] a, double[] b) {
        return new double[]{a[0] + b[0], a[1] + b[1], a[2] + b[2], a[3] + b[3]};
    }

    private static double[] sub(double[] a, double[] b) {
        return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2], a[3] - b[3]};
    }

    /** Signed distance from point to plane (unit normal, so this is true distance). */
    public float planeDistance(int plane, double x, double y, double z) {
        checkPlane(plane);
        int o = plane * 4;
        return (float) (planes[o] * x + planes[o + 1] * y + planes[o + 2] * z + planes[o + 3]);
    }

    /** Copy of plane {@code index} as {a,b,c,d}. */
    public float[] plane(int index) {
        checkPlane(index);
        int o = index * 4;
        return new float[]{planes[o], planes[o + 1], planes[o + 2], planes[o + 3]};
    }

    private static void checkPlane(int plane) {
        if (plane < 0 || plane >= PLANE_COUNT) {
            throw new IllegalArgumentException("plane must be 0..5, got " + plane);
        }
    }

    /**
     * AABB vs frustum test (positive-vertex test): for each plane pick the
     * box corner furthest along the plane normal; if even that corner is
     * outside, the whole box is outside.
     *
     * @return true if the box may be visible ( intersects or inside frustum).
     */
    public boolean intersectsAabb(double minX, double minY, double minZ,
                                  double maxX, double maxY, double maxZ) {
        for (int i = 0; i < PLANE_COUNT; i++) {
            int o = i * 4;
            double a = planes[o], b = planes[o + 1], c = planes[o + 2], d = planes[o + 3];
            double x = a >= 0 ? maxX : minX;
            double y = b >= 0 ? maxY : minY;
            double z = c >= 0 ? maxZ : minZ;
            if (a * x + b * y + c * z + d < 0) {
                return false;
            }
        }
        return true;
    }

    /** Sphere vs frustum: false only if the sphere is fully outside some plane. */
    public boolean intersectsSphere(double cx, double cy, double cz, double radius) {
        for (int i = 0; i < PLANE_COUNT; i++) {
            if (planeDistance(i, cx, cy, cz) < -radius) {
                return false;
            }
        }
        return true;
    }

    /** Frustum test for a whole section cube. */
    public boolean intersectsSection(SectionPos section, int sectionSize) {
        double minX = section.x() * (double) sectionSize;
        double minY = section.y() * (double) sectionSize;
        double minZ = section.z() * (double) sectionSize;
        return intersectsAabb(minX, minY, minZ,
                minX + sectionSize, minY + sectionSize, minZ + sectionSize);
    }

    /** True if the section centre is inside the frustum (cheap approx; prefer intersectsSection). */
    public boolean containsSectionCenter(SectionPos section, int sectionSize) {
        return intersectsSphere(section.center(0, sectionSize),
                section.center(1, sectionSize),
                section.center(2, sectionSize),
                sectionSize * 0.5);
    }
}
