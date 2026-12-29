# novarender — Benchmark & Test Harness

> Owner: Bench Bora (task `0a7a7197`). Scope: `src/test/**` + this file.
> Verification runs on **GitHub Actions** (direction change, 2026-12-29).
> No local JDK runs are used as evidence; numbers below are a protocol, not results.

---

## 1. What exists today, verified against source

Four dependency-free headless mains. No JUnit, no JMH, no Minecraft, no LWJGL.
Exit code is the verdict: non-zero on any failed check.

| Main class | Source | Packages it needs |
|---|---|---|
| `com.novarender.mesh.MeshSelfTest` | `src/test/java/com/novarender/mesh/MeshSelfTest.java` | `com.novarender.mesh` (main) |
| `com.novarender.render.cull.CullSelfTest` | `src/test/java/com/novarender/render/cull/CullSelfTest.java` | `com.novarender.render.cull` (main) |
| `com.novarender.engine.ChunkTaskSchedulerTest` | `src/test/java/com/novarender/engine/ChunkTaskSchedulerTest.java` | `com.novarender.engine` (main) |
| `com.novarender.bench.BenchMain` | `src/test/java/com/novarender/bench/BenchMain.java` | `com.novarender.mesh` + `com.novarender.render.cull` (main) |

What each proves:

- **MeshSelfTest** — vertex format round-trip, empty section, single cube (6 quads /
  24 verts), shared-face culling, halo culling, full-section greedy merge to 6 quads
  (exact mode: 6×256), greedy blocked by a light step, layer separation + glass
  culling, AO levels, triangle winding vs face normals, top tile + tint UV.
- **CullSelfTest** — frustum identity/perspective, face openness, section behind a
  fully opaque wall is occlusion-culled while the wall itself stays visible, tunnel
  anywhere through the wall restores visibility, detour *over* the wall restores
  visibility, distance/lifetime hysteresis, decider check combination, SectionPos math.
- **ChunkTaskSchedulerTest** — deterministic manual-mode proof: priority order
  (visible-near → visible-far → hidden), stale pending dropped before build, stale
  completed dropped at apply, stale submit rejected, backpressure cap, apply budget,
  async smoke (apply only on caller thread), failure isolation.
- **BenchMain** — timing only plus its own cheap invariants (see §3). Default run prints
  a header line (`java.version`, CPU cores, OS/arch) so CI columns can be compared
  honestly. Flags: `--quick` (smoke), `--csv` (machine-readable rows + no header).

These mains are the CI selftest job's whole contract. Nothing else in `src/test/**`
is needed: do not glob extra test sources into the job.

---

## 2. CI selftest job — exact spec for Architect Nova (task `63600548`)

### 2.1 Environment

- JDK **21** (`actions/setup-java` with `distribution: temurin`, `java-version: '21'`).
  The project targets release 21; the render code needs 21, so do not use a lower JDK.
- Runner: default `ubuntu-latest`. These mains are pure Java (no LWJGL, no natives),
  so Xvfb/display is not needed.
- No Gradle/Loom for this job. Plain `javac`/`java` over the source lists below.
  (A Loom build job can exist separately; this spec is the headless selftest job only.)

### 2.2 Compile (one `javac` invocation, four source roots)

Exclude anything under `render/gl` (contains LWJGL imports in `Gl33RenderDevice`) and
anything in `src/client` (Fabric client entrypoint). The pure packages are:

```
src/main/java/com/novarender/mesh
src/main/java/com/novarender/render/cull
src/main/java/com/novarender/engine
src/test/java/com/novarender/mesh
src/test/java/com/novarender/render/cull
src/test/java/com/novarender/engine
src/test/java/com/novarender/bench
```

Bash (single step, from repo root):

```bash
mkdir -p out-test
find src/main/java/com/novarender/mesh \
     src/main/java/com/novarender/render/cull \
     src/main/java/com/novarender/engine \
     src/test/java/com/novarender/mesh \
     src/test/java/com/novarender/render/cull \
     src/test/java/com/novarender/engine \
     src/test/java/com/novarender/bench \
     -name '*.java' > sources.txt
javac -d out-test @sources.txt
```

Windows note for local parity (not needed in CI): PowerShell has no `find`
parameter expansion for these paths the same way; use
`(Get-ChildItem -Recurse src/main/java/com/novarender/mesh,src/main/java/com/novarender/render/cull -Filter *.java).FullName`
style collection, mirroring the exact package list above — never recurse into
`render/gl` or `src/client`.

### 2.3 Run (exact main classes, in this order)

```bash
java -cp out-test com.novarender.mesh.MeshSelfTest
java -cp out-test com.novarender.render.cull.CullSelfTest
java -cp out-test com.novarender.engine.ChunkTaskSchedulerTest
java -cp out-test com.novarender.bench.BenchMain --quick --csv
```

- Classpath is just `out-test`. No dependency jars.
- Each java invocation must fail the job on non-zero exit: run them as separate
  commands or with `set -e` so an early failure is never masked by a later `&&` chain
  that swallows the exit code. Recommended: four separate `run:` lines (one per main)
  so the failing main is obvious in the log.
- `BenchMain --quick --csv` is the smoke/budget guard for CI. The full (non-`--quick`)
  run is a manual/benchmark lane, not a per-push gate (see §3).

### 2.4 Expected output markers (grep-able pass signals)

- MeshSelfTest: `PASS: N checks` (all checks passed).
- CullSelfTest: `RESULT: OK` with `passed=N failed=0`.
- ChunkTaskSchedulerTest: `ALL TESTS PASSED`.
- BenchMain (plain run): `INVARIANTS: ALL PASS`. In `--csv` mode the invariants still
  guard the exit code but the PASS lines are suppressed in favour of CSV rows; the job
  verdict is the exit code. If you want human-readable proof in the log, run
  `BenchMain --quick` (no `--csv`) once in addition, or upload the `--csv` output as an
  artifact.

### 2.5 Upload the bench CSV as an artifact

To make numbers comparable across runs/commits, persist the CSV:

```yaml
- name: Bench (full)
  if: github.event_name == 'workflow_dispatch'
  run: java -cp out-test com.novarender.bench.BenchMain --csv > bench.csv
- uses: actions/upload-artifact@v4
  if: github.event_name == 'workflow_dispatch'
  with:
    name: novarender-bench-${{ github.sha }}
    path: bench.csv
```

Full runs stay manual (`workflow_dispatch`) — they are for tracking, not gating.

### 2.6 What must NOT be in this job

- No Minecraft/GL dependency resolution (no Loom, no LWJGL download) — that is a
  separate job's concern. If a future main needs MC types, it does not belong here.
- No vendored Sodium code copying; the mains test our own clean-room packages only.

---

## 3. Micro-benchmarks (BenchMain) — scenarios and honest reading

`BenchMain` times synthetic, deterministic inputs (fixed seed `0xC0FFEE`) with
warmup rounds + median-of-rounds `System.nanoTime`, feeding every result into a
checksum blackhole so the JIT cannot eliminate the work. Scenarios:

**Meshing**
- `mesh/capture-terrain` — `SectionSnapshot.capture` over the mixed-terrain sampler.
- `mesh/build-empty/greedy+ao` — empty 16³ section, greedy+AO+shade.
- `mesh/build-terrain/greedy+ao` / `exact+ao` / `greedy-noao` — mixed terrain under
  the three shipping/debug option sets.
- `mesh/build-full/greedy+ao` — section+halo all opaque (boundary faces culled by halo).
- `mesh/build-checkerboard/greedy+ao` — maximal exposed-face stress.
- `mesh/stage-terrain` — `GlStaging.stage` packing of the terrain mesh.

**Culling** (candidate set = 17³ = 4913 sections centred on the camera section)
- `cull/occlusion-open-17cubed`, `cull/occlusion-wall-17cubed`,
  `cull/occlusion-mixed-17cubed` — `SectionVisibility.compute` in open / walled /
  hashed-mixed voxel worlds.
- `cull/frustum-intersects-17cubed` — `Frustum.intersectsSection` sweep.
- `cull/decide-full-17cubed` — `CullDecider.decide` (distance → frustum → occlusion)
  with a precomputed visibility result.

BenchMain invariants (exit-code gates, run before timing): section-only solid greedy
quads == 6; section+halo solid greedy quads == 0; empty section 0 quads and 0 staging
buffers; terrain mesh non-empty and greedy ≤ exact; open-world far section visible;
wall-front visible, behind-wall and deep sections occluded. A red invariant means
the timing columns are meaningless — treat any such run as invalid.

Reading the numbers:

- Compare **same machine, same JDK** columns only. CI runners are shared and noisy:
  use BenchMain CI rows for *regression signal* (large relative moves), not absolute
  FPS claims. Report median ns/op and ops/sec; keep the checksum column when
  publishing a table — a zero checksum means the work was eliminated and the run is void.
  (Caveat, fixed in BenchMain: probes must not return a bare count that is legitimately
  zero — an open world occludes nothing, so `occludedCount()` alone sums to 0 without
  any elimination. The cull probes now return `visibleCount()*1024 + occludedCount()`,
  which is non-zero whenever the BFS actually visited sections.)
- BenchMain measures pure-Java hot loops on synthetic data. It says nothing about
  draw calls, shader cost, upload bandwidth, or frame pacing. For those, use §4.

---

## 4. In-game FPS protocol (vanilla vs Sodium vs novarender)

Headless numbers never justify an FPS claim. Any "×% faster" statement requires this
protocol, with all three variants measured under identical conditions.

### 4.1 Fixed conditions (identical for every variant)

- Same machine, same OS, same GPU/driver, same power plan, mains power, background
  load minimised. Record all of it in the results table (§4.4).
- Same Minecraft version (**1.21.11**), same Fabric Loader build, same Java (21).
- Same world: a single saved world reused byte-for-byte, same seed, same spawn,
  same gamemode (creative, spectator off), cheats/simulation settings identical.
- Same graphics settings: render distance, simulation distance, particles, clouds,
  biome blend, entity shadows, mipmaps, VSync off (or on — but identical), resolution
  identical, fullscreen identical, FPS limiter unlimited.
- Same mod set except the one variable under test:
  1. **Vanilla** — no renderer mod.
  2. **Sodium** — Sodium (specify exact build/commit), Sodium extras off unless noted.
  3. **novarender** — exact commit SHA, any config file committed with results.
- Warm-up: load the world, let chunks mesh fully (stable FPS for ≥ 60 s stationary),
  then start measuring. Discard the first run of each variant.

### 4.2 Measurement

- Use a profiler with frame-time output: **spark** (or the built-in profiler/F3 pie
  plus a frame-time capture). Record raw frame times, not only the FPS counter.
- For each variant: **≥ 5 runs** of the same fixed route (a scripted walk/fly path of
  fixed length at fixed speed, or a repeatable `/tp` + look-direction script).
  Report the **median** run (by median frame time), plus the median frame time and
  1% low. A single run is an anecdote, not evidence.
- Keep the camera path identical: same teleport targets, same yaw/pitch, same speed.
  Chunk loading differences between variants are part of the result — note them
  (e.g. "novarender still meshing at t=10 s") rather than hiding them.
- Do not change settings between variants "to be fair". Fair means identical.

### 4.3 Scenes (measure each; do not cherry-pick the flattering one)

1. **Spawn overview** — stationary, looking at loaded terrain.
2. **Dense forest/plain flyover** — foliage + many sections, fixed route.
3. **Cave/underground** — occlusion-heavy, caves dense.
4. **Built-up area** — entities + many block entities, translucent surfaces.
5. **Chunk-load stress** — elytra/fast flight into unloaded chunks (meshing-bound).

### 4.4 Results template (fill in; empty cells stay empty, never estimated)

| Field | Vanilla | Sodium | novarender |
|---|---|---|---|
| Commit / build | | | |
| Median frame time (ms) | | | |
| Median FPS | | | |
| 1% low FPS | | | |
| Runs (n) | | | |
| Scene route | | | |
| Notes (meshing stalls, etc.) | | | |

Environment block: CPU, GPU + driver, RAM, OS, Java, MC 1.21.11, loader version,
render/simulation distance, resolution, date. No number enters a README or release
note without this block and ≥ 5 runs behind it.

---

## 5. What compiles/runs headless vs what needs the MC runtime

Verified by import inspection of every package (2026-12-29):

**Headless (pure Java, no MC/LWJGL) — covered by §2's job:**
- `com.novarender.mesh` (16 files incl. `GlStaging`, `SectionSnapshot`,
  `SectionMeshBuilder`) — imports only `java.util` / `java.nio`.
- `com.novarender.render.cull` (7 files) — pure Java; `VoxelAccess` is the seam the
  Fabric adapter will implement later.
- `com.novarender.engine` (3 files) — pure Java, manual mode is fully deterministic.

**Needs the MC/LWJGL runtime — excluded from the headless job:**
- `com.novarender.render.gl.Gl33RenderDevice` — imports `org.lwjgl.opengl.*`;
  compiling it needs the LWJGL jar, and running it needs a current GL context on the
  render thread (Minecraft normally supplies that context).
- `src/client/**` (`NovaRenderClient`) — Fabric `ClientModInitializer`; runs inside
  the Fabric client lifecycle only.
- Mixin configs (`novarender.mixins.json`, `novarender.client.mixins.json`) — inert
  until the Fabric/Mixin loader applies them at runtime; nothing to compile headless.

**Not yet present (do not invent tests for them):** no JUnit suite, no JMH, no
GameTest harness. If later work adds MC-coupled tests under `src/gametest` or similar,
they get their own CI job with Loom; they must not pollute the pure-Java job above.

**Withheld deliberately:** there are no in-game FPS numbers in this repo yet, and none
should be quoted until §4 is executed and §4.4 is filled with measured medians. The
BenchMain CI artifacts (§2.5) are the only performance numbers that exist, and they
are synthetic-input micro-benchmarks — label them as such wherever they appear.

---

## 6. Reproduce locally (Windows, mirrors CI)

Local JDK/jdeps tooling is broken on the dev box (the Oracle `javapath` shim points at
a missing `C:\Program Files\Java\jdk-21`, so `java`/`javac` fail to start and the VSCode
bundled JRE lacks a `modules` image). **Do not treat a failed local run as a code
verdict** — push to CI instead. When a working JDK 21 is present:

```powershell
$jdk = 'C:\path\to\jdk-21\bin'            # real JDK, not the javapath shim
$sources = @(
  (Get-ChildItem -Recurse src/main/java/com/novarender/mesh,
                          src/main/java/com/novarender/render/cull,
                          src/main/java/com/novarender/engine,
                          src/test/java/com/novarender/mesh,
                          src/test/java/com/novarender/render/cull,
                          src/test/java/com/novarender/engine,
                          src/test/java/com/novarender/bench -Filter *.java).FullName)
New-Item -ItemType Directory -Force out-test | Out-Null
& "$jdk\javac.exe" -d out-test $sources
& "$jdk\java.exe" -cp out-test com.novarender.mesh.MeshSelfTest
& "$jdk\java.exe" -cp out-test com.novarender.render.cull.CullSelfTest
& "$jdk\java.exe" -cp out-test com.novarender.engine.ChunkTaskSchedulerTest
& "$jdk\java.exe" -cp out-test com.novarender.bench.BenchMain --quick
```

---

*Sources: `src/test/java/com/novarender/{mesh/…,render/cull/…,engine/…,bench/…}`;
`src/main/java/com/novarender/{mesh,render/cull,engine,*}` import inspection;
`docs/RESEARCH.md` for the 1.21.11 version pins referenced in §4.*
