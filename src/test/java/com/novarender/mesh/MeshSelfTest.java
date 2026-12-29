package com.novarender.mesh;

/**
 * Dependency-free verification harness (no JUnit needed):
 *   javac -d out $(find src/main/java/com/novarender/mesh src/test/java/com/novarender/mesh -name '*.java')
 *   java -cp out com.novarender.mesh.MeshSelfTest
 * Exits non-zero (AssertionError) on the first failure.
 */
public final class MeshSelfTest {
    private static int checks;

    /** Fake sampler over the full -1..16 halo range. */
    static final class Fake implements SectionSampler {
        final MeshBlockInfo[] infos = new MeshBlockInfo[SectionSnapshot.CELLS];
        final int[] lights = new int[SectionSnapshot.CELLS];

        Fake() {
            java.util.Arrays.fill(infos, MeshBlockInfo.AIR);
            java.util.Arrays.fill(lights, LightPack.FULL_SKY);
        }

        Fake block(int x, int y, int z, MeshBlockInfo info) {
            infos[SectionSnapshot.index(x, y, z)] = info;
            return this;
        }

        Fake light(int x, int y, int z, int packed) {
            lights[SectionSnapshot.index(x, y, z)] = packed;
            return this;
        }

        public MeshBlockInfo infoAt(int x, int y, int z) { return infos[SectionSnapshot.index(x, y, z)]; }
        public int lightAt(int x, int y, int z) { return lights[SectionSnapshot.index(x, y, z)]; }
    }

    private static SectionMesh build(Fake fake) {
        return build(fake, MeshOptions.DEFAULT);
    }

    private static SectionMesh build(Fake fake, MeshOptions options) {
        SectionSnapshot snap = SectionSnapshot.capture(fake);
        return new SectionMeshBuilder().build(new SectionPos(0, 0, 0), snap, new AtlasGrid(16), options);
    }

    private static int quadsWithFace(SectionMesh mesh, RenderLayer layer, FaceId face) {
        LayerMesh lm = mesh.layer(layer);
        int[] verts = lm.vertexArray();
        int[] idx = lm.indexArray();
        int n = 0;
        for (int i = 0; i < idx.length; i += 6) {
            int firstVertex = idx[i];
            int posWord = verts[firstVertex * VertexFormat.STRIDE_INTS];
            if (VertexFormat.faceOf(posWord) == face) n++;
        }
        return n;
    }

    private static int vertexAt(SectionMesh mesh, RenderLayer layer, FaceId face, int x, int y, int z) {
        int[] verts = mesh.layer(layer).vertexArray();
        for (int v = 0; v < verts.length / VertexFormat.STRIDE_INTS; v++) {
            int p = verts[v * VertexFormat.STRIDE_INTS];
            if (VertexFormat.faceOf(p) == face
                    && VertexFormat.xOf(p) == x && VertexFormat.yOf(p) == y && VertexFormat.zOf(p) == z) {
                return verts[v * VertexFormat.STRIDE_INTS + 3];
            }
        }
        throw new AssertionError("no vertex face=" + face + " at " + x + "," + y + "," + z);
    }

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + label);
    }

    public static void main(String[] args) {
        testVertexFormatRoundTrip();
        testEmptySection();
        testSingleCube();
        testTwoCubesSharedFaceCulled();
        testHaloCulling();
        testFullSectionGreedy();
        testGreedyRespectsLightStep();
        testLayersAndGlass();
        testAoLevels();
        testWindingNormals();
        testTopTileAndTintUv();
        testGlStaging();
        System.out.println("PASS: " + checks + " checks");
    }

    private static void testVertexFormatRoundTrip() {
        int pos = VertexFormat.packPos(16, 3, 9, FaceId.NEG_Z, RenderLayer.TRANSLUCENT);
        check(VertexFormat.xOf(pos) == 16 && VertexFormat.yOf(pos) == 3 && VertexFormat.zOf(pos) == 9,
                "pos round-trip");
        check(VertexFormat.faceOf(pos) == FaceId.NEG_Z
                && VertexFormat.layerOf(pos) == RenderLayer.TRANSLUCENT, "pos face/layer round-trip");
        int light = VertexFormat.packLight(7, 15, 0, 128);
        check(VertexFormat.blockLightOf(light) == 7 && VertexFormat.skyLightOf(light) == 15
                && VertexFormat.aoOf(light) == 115 && VertexFormat.shadeOf(light) == 128,
                "light round-trip");
        check(VertexFormat.uOf(VertexFormat.packUv(0f, 1f)) == 0
                && VertexFormat.vOf(VertexFormat.packUv(0f, 1f)) == 65535, "uv quantize");
    }

    private static void testEmptySection() {
        SectionMesh mesh = build(new Fake());
        check(mesh.isEmpty() && mesh.totalQuads() == 0, "empty section has no geometry");
    }

    private static void testSingleCube() {
        Fake fake = new Fake().block(5, 5, 5, MeshBlockInfo.opaqueCube(3));
        SectionMesh mesh = build(fake);
        check(mesh.totalQuads() == 6, "single cube = 6 quads, got " + mesh.totalQuads());
        check(mesh.layer(RenderLayer.SOLID).quadCount() == 6, "single cube all solid");
        check(mesh.layer(RenderLayer.CUTOUT).isEmpty()
                && mesh.layer(RenderLayer.TRANSLUCENT).isEmpty(), "other layers empty");
        check(mesh.totalVertices() == 24, "single cube = 24 verts");
    }

    private static void testTwoCubesSharedFaceCulled() {
        Fake fake = new Fake()
                .block(5, 5, 5, MeshBlockInfo.opaqueCube(3))
                .block(6, 5, 5, MeshBlockInfo.opaqueCube(3));
        SectionMesh mesh = build(fake, MeshOptions.EXACT_FACES);
        check(mesh.totalQuads() == 10, "two cubes share one culled face pair, got " + mesh.totalQuads());
    }

    private static void testHaloCulling() {
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        Fake fake = new Fake().block(15, 5, 5, stone).block(16, 5, 5, stone);
        SectionMesh mesh = build(fake, MeshOptions.EXACT_FACES);
        // Edge cube loses +X to the halo neighbour; halo cube is outside the section (not meshed).
        check(quadsWithFace(mesh, RenderLayer.SOLID, FaceId.POS_X) == 0, "halo neighbour culls +X face");
        check(mesh.totalQuads() == 5, "edge cube = 5 quads, got " + mesh.totalQuads());
    }

    private static void testFullSectionGreedy() {
        Fake fake = new Fake();
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        for (int z = 0; z < 16; z++)
            for (int y = 0; y < 16; y++)
                for (int x = 0; x < 16; x++) fake.block(x, y, z, stone);
        SectionMesh mesh = build(fake);
        check(mesh.totalQuads() == 6, "full uniform section greedy-merges to 6 quads, got " + mesh.totalQuads());
        check(mesh.totalVertices() == 24, "full section = 24 verts");
        SectionMesh exact = build(fake, MeshOptions.EXACT_FACES);
        check(exact.totalQuads() == 6 * 256, "exact mode = surface only, got " + exact.totalQuads());
    }

    private static void testGreedyRespectsLightStep() {
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        Fake same = new Fake().block(4, 5, 5, stone).block(5, 5, 5, stone);
        check(quadsWithFace(build(same), RenderLayer.SOLID, FaceId.POS_Y) == 1,
                "uniform light merges top faces into 1 quad");
        Fake stepped = new Fake().block(4, 5, 5, stone).block(5, 5, 5, stone)
                .light(5, 5, 5, LightPack.pack(0, 7));
        check(quadsWithFace(build(stepped), RenderLayer.SOLID, FaceId.POS_Y) == 2,
                "light step prevents top-face merge");
    }

    private static void testLayersAndGlass() {
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        MeshBlockInfo glass = MeshBlockInfo.translucentCube(9, 42);
        Fake fake = new Fake().block(5, 5, 5, stone).block(6, 5, 5, glass);
        SectionMesh mesh = build(fake, MeshOptions.EXACT_FACES);
        check(mesh.layer(RenderLayer.SOLID).quadCount() == 6,
                "stone keeps face toward glass, got " + mesh.layer(RenderLayer.SOLID).quadCount());
        check(mesh.layer(RenderLayer.TRANSLUCENT).quadCount() == 5,
                "glass loses face inside opaque stone, got " + mesh.layer(RenderLayer.TRANSLUCENT).quadCount());

        Fake twoGlass = new Fake().block(5, 5, 5, glass).block(6, 5, 5, glass);
        SectionMesh glassMesh = build(twoGlass, MeshOptions.EXACT_FACES);
        check(glassMesh.layer(RenderLayer.TRANSLUCENT).quadCount() == 10,
                "glass-on-glass shared faces culled, got " + glassMesh.layer(RenderLayer.TRANSLUCENT).quadCount());

        Fake leaves = new Fake().block(5, 5, 5, MeshBlockInfo.cutoutCube(7));
        check(build(leaves).layer(RenderLayer.CUTOUT).quadCount() == 6, "cutout layer separation");
    }

    private static void testAoLevels() {
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        // Top face of (5,5,5): vertex at (6,6,6) samples layer y=6 cells
        // side1=(5,6,6), side2=(6,6,5), corner=(6,6,6).
        Fake cornerOnly = new Fake()
                .block(5, 5, 5, stone)
                .block(6, 6, 6, stone);
        int word = vertexAt(build(cornerOnly, MeshOptions.EXACT_FACES), RenderLayer.SOLID, FaceId.POS_Y, 6, 6, 6);
        check(VertexFormat.aoOf(word) == VertexFormat.AO_ALPHA[2],
                "corner-only occlusion -> AO level 2, got " + VertexFormat.aoOf(word));

        Fake boxedIn = new Fake()
                .block(5, 5, 5, stone)
                .block(5, 6, 6, stone).block(6, 6, 5, stone).block(6, 6, 6, stone);
        int dark = vertexAt(build(boxedIn, MeshOptions.EXACT_FACES), RenderLayer.SOLID, FaceId.POS_Y, 6, 6, 6);
        check(VertexFormat.aoOf(dark) == VertexFormat.AO_ALPHA[0],
                "both sides occluded -> AO level 0, got " + VertexFormat.aoOf(dark));

        int unoccluded = vertexAt(build(new Fake().block(5, 5, 5, stone), MeshOptions.EXACT_FACES),
                RenderLayer.SOLID, FaceId.POS_Y, 6, 6, 6);
        check(VertexFormat.aoOf(unoccluded) == 255, "open vertex -> AO 255");
    }

    private static void testWindingNormals() {
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        Fake fake = new Fake()
                .block(5, 5, 5, stone).block(6, 5, 5, MeshBlockInfo.translucentCube(9, 1))
                .block(5, 6, 5, MeshBlockInfo.cutoutCube(7));
        SectionMesh mesh = build(fake, MeshOptions.EXACT_FACES);
        for (RenderLayer layer : RenderLayer.values()) {
            int[] verts = mesh.layer(layer).vertexArray();
            int[] idx = mesh.layer(layer).indexArray();
            for (int i = 0; i < idx.length; i += 3) {
                int[] a = xyz(verts, idx[i]), b = xyz(verts, idx[i + 1]), c = xyz(verts, idx[i + 2]);
                int ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
                int vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
                int cx = uy * vz - uz * vy, cy = uz * vx - ux * vz, cz = ux * vy - uy * vx;
                FaceId face = VertexFormat.faceOf(verts[idx[i] * VertexFormat.STRIDE_INTS]);
                check(cx * face.dx + cy * face.dy + cz * face.dz > 0,
                        "triangle normal agrees with " + face + " in " + layer);
            }
        }
    }

    private static int[] xyz(int[] verts, int vertexIndex) {
        int p = verts[vertexIndex * VertexFormat.STRIDE_INTS];
        return new int[]{VertexFormat.xOf(p), VertexFormat.yOf(p), VertexFormat.zOf(p)};
    }

    private static void testTopTileAndTintUv() {
        MeshBlockInfo grassLike = MeshBlockInfo.opaqueCube(17, 18, 19).withTint(0x7FB069);
        SectionMesh mesh = build(new Fake().block(5, 5, 5, grassLike), MeshOptions.EXACT_FACES);
        int word = vertexAt(mesh, RenderLayer.SOLID, FaceId.POS_Y, 5, 6, 5);
        int uv = mesh.layer(RenderLayer.SOLID).vertexArray()[vertexIndexOf(mesh, FaceId.POS_Y, 5, 6, 5)
                * VertexFormat.STRIDE_INTS + 1];
        check(VertexFormat.uOf(uv) == Math.round((17 % 16) / 16f * 65535),
                "top face uses top tile (17), u=" + VertexFormat.uOf(uv));
        int color = mesh.layer(RenderLayer.SOLID).vertexArray()[vertexIndexOf(mesh, FaceId.POS_Y, 5, 6, 5)
                * VertexFormat.STRIDE_INTS + 2];
        check((color & 0xFFFFFF) == 0x7FB069, "tint baked into color word");
        check(VertexFormat.shadeOf(word) == 255, "top face shade = 1.0");
    }

    private static void testGlStaging() {
        Fake fake = new Fake()
                .block(5, 5, 5, MeshBlockInfo.opaqueCube(3))
                .block(6, 5, 5, MeshBlockInfo.translucentCube(9, 42));
        SectionMesh mesh = build(fake, MeshOptions.EXACT_FACES);
        GlStaging.Staging[] staged = GlStaging.stage(mesh);
        check(staged.length == 2, "staging skips empty cutout layer, got " + staged.length);
        for (GlStaging.Staging s : staged) {
            check((s.indexOffsetInBufferBytes() & 3) == 0, "index offset 4-aligned");
            check(s.indexOffsetInBufferBytes() == s.vertexBytes(), "indices follow vertices");
            check(s.totalBytes() == s.vertexBytes() + s.indexCount() * 4, "staging size");
            check(s.layerId() == s.layer().ordinal() && s.materialId() == 0, "layer/material ids");
            check(s.baseVertexForRegionOffset(160) == 10, "baseVertex = offset/stride");
            // Little-endian round-trip of the first vertex word.
            check(s.vertexAndIndexBytes().getInt(0) == mesh.layer(s.layer()).vertexArray()[0],
                    "vertex bytes round-trip LE");
        }
        check(GlStaging.stage(build(new Fake())).length == 0, "empty section stages nothing");
    }

    private static int vertexIndexOf(SectionMesh mesh, FaceId face, int x, int y, int z) {
        int[] verts = mesh.layer(RenderLayer.SOLID).vertexArray();
        for (int v = 0; v < verts.length / VertexFormat.STRIDE_INTS; v++) {
            int p = verts[v * VertexFormat.STRIDE_INTS];
            if (VertexFormat.faceOf(p) == face && VertexFormat.xOf(p) == x
                    && VertexFormat.yOf(p) == y && VertexFormat.zOf(p) == z) return v;
        }
        throw new AssertionError("vertex not found");
    }
}
