package com.novarender.bench;

import com.novarender.mesh.AtlasGrid;
import com.novarender.mesh.GlStaging;
import com.novarender.mesh.LightPack;
import com.novarender.mesh.MeshBlockInfo;
import com.novarender.mesh.MeshOptions;
import com.novarender.mesh.SectionMesh;
import com.novarender.mesh.SectionMeshBuilder;
import com.novarender.mesh.SectionSampler;
import com.novarender.mesh.SectionSnapshot;
import com.novarender.render.cull.CullDecider;
import com.novarender.render.cull.CullingConfig;
import com.novarender.render.cull.Frustum;
import com.novarender.render.cull.SectionPos;
import com.novarender.render.cull.SectionVisibility;
import com.novarender.render.cull.VisibilityResult;
import com.novarender.render.cull.VoxelAccess;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Headless micro-benchmarks for novarender's pure-Java hot loops:
 * snapshot capture, section meshing (greedy / exact / no-AO), GL staging
 * packing, occlusion BFS, and frustum+distance+occlusion decisions.
 *
 * <p>No Minecraft, no LWJGL, no JMH: plain {@code System.nanoTime} rounds
 * with warmup, median-of-rounds reporting, and a checksum blackhole so the
 * JIT cannot dead-code-eliminate the work. Inputs are deterministic
 * synthetic samplers (fixed seed), so numbers are comparable run-to-run on
 * the same machine but are <em>not</em> in-game FPS — see docs/BENCH.md.
 *
 * <pre>
 *   javac -d out-bench &lt;mesh sources&gt; &lt;cull sources&gt; src/test/java/com/novarender/bench/BenchMain.java
 *   java  -cp out-bench com.novarender.bench.BenchMain [--quick] [--csv]
 * </pre>
 *
 * Exits non-zero if any cheap correctness invariant fails.
 */
public final class BenchMain {

    private static long blackhole;
    private static int failures;

    @FunctionalInterface
    private interface Op {
        long run(int i);
    }

    private record Row(String name, long ops, double nsPerOp, long checksum) {}

    private static final List<Row> ROWS = new ArrayList<>();

    // ------------------------------------------------------------------ sampler

    /** Array-backed sampler over the full -1..16 halo range. */
    static final class ArraySampler implements SectionSampler {
        final MeshBlockInfo[] infos = new MeshBlockInfo[SectionSnapshot.CELLS];
        final int[] lights = new int[SectionSnapshot.CELLS];

        ArraySampler() {
            Arrays.fill(infos, MeshBlockInfo.AIR);
            Arrays.fill(lights, LightPack.FULL_SKY);
        }

        ArraySampler block(int x, int y, int z, MeshBlockInfo info) {
            infos[SectionSnapshot.index(x, y, z)] = info;
            return this;
        }

        ArraySampler light(int x, int y, int z, int packed) {
            lights[SectionSnapshot.index(x, y, z)] = packed;
            return this;
        }

        @Override public MeshBlockInfo infoAt(int x, int y, int z) {
            return infos[SectionSnapshot.index(x, y, z)];
        }

        @Override public int lightAt(int x, int y, int z) {
            return lights[SectionSnapshot.index(x, y, z)];
        }
    }

    /** Deterministic mixed terrain: grass/dirt/stone strata, height undulation,
     *  depth-attenuated sky light, sprinkled leaves/glass. Fixed seed. */
    static ArraySampler terrainSampler() {
        ArraySampler s = new ArraySampler();
        Random rng = new Random(0xC0FFEE);
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        MeshBlockInfo dirt = MeshBlockInfo.opaqueCube(2);
        MeshBlockInfo grass = MeshBlockInfo.opaqueCube(17, 18, 19);
        MeshBlockInfo leaves = MeshBlockInfo.cutoutCube(7);
        MeshBlockInfo glass = MeshBlockInfo.translucentCube(9, 42);
        for (int z = -1; z <= 16; z++) {
            for (int x = -1; x <= 16; x++) {
                int surface = 8 + ((x * 31 + z * 17) & 7); // 8..15
                for (int y = -1; y <= 16; y++) {
                    MeshBlockInfo info;
                    int sky = 15;
                    if (y == -1) {
                        info = stone; // ground continues into the halo
                        sky = 0;
                    } else if (y > surface) {
                        int r = rng.nextInt(64);
                        info = r == 0 ? leaves : (r == 1 ? glass : MeshBlockInfo.AIR);
                    } else if (y == surface) {
                        info = grass;
                    } else if (surface - y <= 3) {
                        info = dirt;
                        sky = Math.max(0, 15 - 3 * (surface - y));
                    } else {
                        info = rng.nextInt(128) == 0 ? glass : stone;
                        sky = 0;
                    }
                    s.block(x, y, z, info);
                    s.light(x, y, z, LightPack.pack(0, sky));
                }
            }
        }
        return s;
    }

    /** Every cell (halo included) the same opaque cube: interior faces all
     *  culled by opaque neighbours, boundary faces culled by the halo. */
    static ArraySampler fullSampler() {
        ArraySampler s = new ArraySampler();
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        for (int z = -1; z <= 16; z++)
            for (int y = -1; y <= 16; y++)
                for (int x = -1; x <= 16; x++) s.block(x, y, z, stone);
        return s;
    }

    /** Section cells solid, halo air: the classic "full section" case whose
     *  surface greedy-merges to exactly 6 quads (MeshSelfTest's expectation). */
    static ArraySampler sectionOnlySampler() {
        ArraySampler s = new ArraySampler();
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        for (int z = 0; z < 16; z++)
            for (int y = 0; y < 16; y++)
                for (int x = 0; x < 16; x++) s.block(x, y, z, stone);
        return s;
    }

    /** Checkerboard of opaque/air: maximal exposed-face stress case. */
    static ArraySampler checkerSampler() {
        ArraySampler s = new ArraySampler();
        MeshBlockInfo stone = MeshBlockInfo.opaqueCube(3);
        for (int z = 0; z < 16; z++)
            for (int y = 0; y < 16; y++)
                for (int x = 0; x < 16; x++)
                    if (((x + y + z) & 1) == 0) s.block(x, y, z, stone);
        return s;
    }

    // ------------------------------------------------------------------ timing

    private static Row time(String name, int warmupRounds, int rounds, int opsPerRound, Op op) {
        long sum = 0;
        for (int w = 0; w < warmupRounds; w++)
            for (int i = 0; i < opsPerRound; i++) sum += op.run(i);

        long[] roundNs = new long[rounds];
        for (int r = 0; r < rounds; r++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < opsPerRound; i++) sum += op.run(i);
            roundNs[r] = System.nanoTime() - t0;
        }
        Arrays.sort(roundNs);
        long medianNs = roundNs[rounds / 2];
        double nsPerOp = (double) medianNs / opsPerRound;
        blackhole += sum;
        Row row = new Row(name, (long) rounds * opsPerRound, nsPerOp, sum);
        ROWS.add(row);
        return row;
    }

    private static void invariant(String label, boolean ok) {
        if (!ok) failures++;
        System.out.println((ok ? "PASS " : "FAIL ") + label);
    }

    private static boolean hasFlag(String[] args, String flag) {
        for (String a : args) if (a.equals(flag)) return true;
        return false;
    }

    private static void printHelp() {
        System.out.println("Usage: BenchMain [--quick] [--csv]");
        System.out.println("  --quick  small op counts (smoke run, ~seconds)");
        System.out.println("  --csv    machine-readable rows only");
    }

    private static void printHeader() {
        System.out.println("novarender headless micro-benchmarks (synthetic inputs, NOT in-game FPS)");
        System.out.println("java=" + System.getProperty("java.version")
                + " cores=" + Runtime.getRuntime().availableProcessors()
                + " os=" + System.getProperty("os.name") + "/" + System.getProperty("os.arch"));
    }

    private static void printRows(boolean csv) {
        if (csv) {
            System.out.println("name,ops,ns_per_op,ops_per_sec,checksum");
            for (Row r : ROWS) {
                System.out.printf("%s,%d,%.2f,%.0f,%d%n",
                        r.name(), r.ops(), r.nsPerOp(), 1e9 / r.nsPerOp(), r.checksum());
            }
            return;
        }
        System.out.printf("%-36s %12s %14s %14s %18s%n", "scenario", "ops", "ns/op (median)", "ops/sec", "checksum");
        for (Row r : ROWS) {
            System.out.printf("%-36s %12d %14.2f %14.0f %18d%n",
                    r.name(), r.ops(), r.nsPerOp(), 1e9 / r.nsPerOp(), r.checksum());
        }
    }

    // ------------------------------------------------------------------ cull helpers

    /** (2*half+1)^3 block of sections centred on the origin section. */
    private static Set<SectionPos> cubeCandidates(int half) {
        Set<SectionPos> set = new HashSet<>();
        for (int z = -half; z <= half; z++)
            for (int y = -half; y <= half; y++)
                for (int x = -half; x <= half; x++) set.add(new SectionPos(x, y, z));
        return set;
    }

    /** Column-major perspective VP (OpenGL depth), camera looking down -Z. */
    private static float[] perspectiveVp(double fovDeg, double aspect, double near, double far) {
        double f = 1.0 / Math.tan(Math.toRadians(fovDeg) / 2.0);
        float[] m = new float[16];
        m[0] = (float) (f / aspect);
        m[5] = (float) f;
        m[10] = (float) ((far + near) / (near - far));
        m[11] = -1f;
        m[14] = (float) (2 * far * near / (near - far));
        return m;
    }

    // ------------------------------------------------------------------ main

    public static void main(String[] args) {
        if (hasFlag(args, "--help")) {
            printHelp();
            return;
        }
        boolean quick = hasFlag(args, "--quick");
        boolean csv = hasFlag(args, "--csv");

        int rounds = quick ? 3 : 5;
        int warmup = quick ? 1 : 2;
        int captureOps = quick ? 200 : 1000;
        int buildOps = quick ? 200 : 1000;
        int stageOps = quick ? 500 : 2000;
        int occOps = quick ? 4 : 20;
        int decideOps = quick ? 20_000 : 200_000;

        if (!csv) printHeader();

        // ---- build synthetic inputs once (outside timing) ----
        ArraySampler terrain = terrainSampler();
        SectionSnapshot terrainSnap = SectionSnapshot.capture(terrain);
        SectionSnapshot emptySnap = SectionSnapshot.capture(new ArraySampler());
        SectionSnapshot fullSnap = SectionSnapshot.capture(fullSampler());
        SectionSnapshot sectionOnlySnap = SectionSnapshot.capture(sectionOnlySampler());
        SectionSnapshot checkerSnap = SectionSnapshot.capture(checkerSampler());

        SectionMeshBuilder builder = new SectionMeshBuilder();
        AtlasGrid atlas = new AtlasGrid(16);
        com.novarender.mesh.SectionPos origin = new com.novarender.mesh.SectionPos(0, 0, 0);

        MeshOptions def = new MeshOptions(true, true, true);    // greedy + AO + shade
        MeshOptions exact = new MeshOptions(false, true, true); // per-face + AO + shade
        MeshOptions noAo = new MeshOptions(true, false, true);  // greedy, no AO

        SectionMesh terrainMesh = builder.build(origin, terrainSnap, atlas, def);

        // ---- correctness invariants (cheap gates; non-zero exit on failure) ----
        invariant("section-only solid greedy quads == 6",
                builder.build(origin, sectionOnlySnap, atlas, def).totalQuads() == 6);
        invariant("section+halo solid greedy quads == 0",
                builder.build(origin, fullSnap, atlas, def).totalQuads() == 0);
        invariant("empty section quads == 0",
                builder.build(origin, emptySnap, atlas, def).totalQuads() == 0);
        invariant("empty section staging == 0 buffers",
                GlStaging.stage(builder.build(origin, emptySnap, atlas, def)).length == 0);
        invariant("terrain mesh non-empty", terrainMesh.totalQuads() > 0);
        invariant("terrain greedy <= exact quads",
                terrainMesh.totalQuads()
                        <= builder.build(origin, terrainSnap, atlas, exact).totalQuads());

        // ---- meshing scenarios ----
        time("mesh/capture-terrain", warmup, rounds, captureOps, i -> {
            SectionSnapshot snap = SectionSnapshot.capture(terrain);
            return snap.lightAt(8, 8, 8) + (snap.infoAt(8, 4, 8).air ? 0 : 1);
        });
        time("mesh/build-empty/greedy+ao", warmup, rounds, buildOps,
                i -> builder.build(origin, emptySnap, atlas, def).totalQuads());
        time("mesh/build-terrain/greedy+ao", warmup, rounds, buildOps,
                i -> builder.build(origin, terrainSnap, atlas, def).totalQuads());
        time("mesh/build-terrain/exact+ao", warmup, rounds, buildOps,
                i -> builder.build(origin, terrainSnap, atlas, exact).totalQuads());
        time("mesh/build-terrain/greedy-noao", warmup, rounds, buildOps,
                i -> builder.build(origin, terrainSnap, atlas, noAo).totalQuads());
        time("mesh/build-full/greedy+ao", warmup, rounds, buildOps,
                i -> builder.build(origin, fullSnap, atlas, def).totalQuads());
        time("mesh/build-checkerboard/greedy+ao", warmup, rounds, buildOps,
                i -> builder.build(origin, checkerSnap, atlas, def).totalQuads());
        time("mesh/stage-terrain", warmup, rounds, stageOps, i -> {
            long bytes = 0;
            for (GlStaging.Staging st : GlStaging.stage(terrainMesh)) bytes += st.totalBytes();
            return bytes;
        });

        // ---- culling scenarios ----
        int half = 8; // 17^3 = 4913 candidate sections
        Set<SectionPos> candidates = cubeCandidates(half);
        SectionPos cameraSection = new SectionPos(0, 0, 0);

        VoxelAccess openWorld = VoxelAccess.empty();
        // Two solid section-columns (sx=1,2) spanning the whole candidate
        // block: everything at sx>=3 is behind sealed faces.
        VoxelAccess wallWorld = (x, y, z) -> x >= 16 && x < 48;
        // Deterministic ~31% opaque hash field.
        VoxelAccess mixedWorld = (x, y, z) -> {
            int h = (x * 3129871) ^ (y * 116129611) ^ (z * 1234567);
            h ^= h >>> 16;
            return (h & 31) < 10;
        };

        SectionVisibility openVis = new SectionVisibility(openWorld, 16);
        SectionVisibility wallVis = new SectionVisibility(wallWorld, 16);
        SectionVisibility mixedVis = new SectionVisibility(mixedWorld, 16);

        VisibilityResult wallResult = wallVis.compute(candidates, cameraSection);
        invariant("open world: far section visible",
                openVis.compute(candidates, cameraSection).isVisible(new SectionPos(half, half, half)));
        invariant("wall: front section visible",
                wallResult.isVisible(new SectionPos(1, 0, 0)));
        invariant("wall: section behind wall occluded",
                wallResult.isOccluded(new SectionPos(3, 0, 0)));
        invariant("wall: deep section occluded",
                wallResult.isOccluded(new SectionPos(half, -half, half)));

        // Return a combined work signal, not occludedCount() alone: in an open
        // world nothing is occluded, so a bare occludedCount() is legitimately 0
        // and its checksum reads like dead-code elimination (see BENCH.md §3).
        time("cull/occlusion-open-17cubed", warmup, rounds, occOps, i -> {
            VisibilityResult r = openVis.compute(candidates, cameraSection);
            return (long) r.visibleCount() * 1024 + r.occludedCount();
        });
        time("cull/occlusion-wall-17cubed", warmup, rounds, occOps, i -> {
            VisibilityResult r = wallVis.compute(candidates, cameraSection);
            return (long) r.visibleCount() * 1024 + r.occludedCount();
        });
        time("cull/occlusion-mixed-17cubed", warmup, rounds, occOps, i -> {
            VisibilityResult r = mixedVis.compute(candidates, cameraSection);
            return (long) r.visibleCount() * 1024 + r.occludedCount();
        });

        // Frustum + combined decision loop (visibility precomputed once).
        Frustum frustum = Frustum.fromViewProjection(perspectiveVp(70.0, 16.0 / 9.0, 0.1, 512.0));
        VisibilityResult mixedResult = mixedVis.compute(candidates, cameraSection);
        CullDecider decider = new CullDecider(new CullingConfig(16, 192.0, 224.0, true, true));
        SectionPos[] candArray = candidates.toArray(new SectionPos[0]);

        time("cull/frustum-intersects-17cubed", warmup, rounds, decideOps, i -> {
            SectionPos s = candArray[i % candArray.length];
            return frustum.intersectsSection(s, 16) ? 1 : 0;
        });
        time("cull/decide-full-17cubed", warmup, rounds, decideOps, i -> {
            SectionPos s = candArray[i % candArray.length];
            return decider.decide(s, 8.0, 8.0, 8.0, frustum, mixedResult).ordinal();
        });

        // ---- report ----
        if (!csv) System.out.println();
        printRows(csv);
        if (!csv) {
            System.out.println("blackhole=" + blackhole + " (work-consumed proof; must be non-zero)");
            System.out.println(failures == 0 ? "INVARIANTS: ALL PASS" : "INVARIANTS: FAILURES=" + failures);
        }
        if (blackhole == 0) {
            System.err.println("FAIL: zero checksum — benchmark work was eliminated");
            System.exit(1);
        }
        if (failures > 0) {
            System.exit(1);
        }
    }
}
