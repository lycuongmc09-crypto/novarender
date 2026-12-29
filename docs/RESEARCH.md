# novarender — Research Notes (Sodium internals + MC 1.21.11)

> Purpose: clean-room design inputs for a Sodium-rival FPS mod on Minecraft **1.21.11 / Fabric**.
> Method: live source/maven/meta fetches 2026-12-29 (session date). Claims without a fetched source are marked **UNVERIFIED**.
> Rule for this project: **reimplement ideas, do not copy Sodium code** (see §4 Licensing).

---

## 1. Sodium architecture essentials to replicate

Source base (VERIFIED): branch `1.21.11/stable` exists, HEAD `2acb1f86e56ab0109cca8d63d6f8c88825b20e68`
- https://github.com/CaffeineMC/sodium/tree/1.21.11/stable
- Branch list: https://api.github.com/repos/CaffeineMC/sodium/branches?per_page=100 (includes `1.21.11/stable`, `dev`, `26.x/stable`)
- Root package: `common/src/main/java/net/caffeinemc/mods/sodium/client/render/chunk/`

Concepts only below — class/method *names* are reference identifiers (forced by the API surface), not copied code.

### 1.1 Chunk meshing threads / async meshing (VERIFIED)

- `compile/executor/ChunkBuilder.java` — `ChunkBuilder(ClientLevel, ChunkVertexType)`:
  - Spawns N long-lived `Thread`s named `Chunk Render Task Executor #i`, priority `NORM_PRIORITY-2`; each worker owns a private `ChunkBuildContext` (per-thread buffers/cache, avoiding cross-core cache sync). Main thread keeps one extra `localContext` for work-stealing.
  - Thread count: config `performance.chunkBuilderThreads`; `0` ⇒ clamp(max(cores/3, cores−6), 1, 10); explicit value capped at core count. ≥1 always.
  - `scheduleTask(task, important, callback, blocking)`, `tryStealTask(job)` (main/helping thread executes a queued job itself), observability: `getTotalRemainingDuration`, `getBusyFraction`, `isBuildQueueEmpty`, `getScheduledJobCount`.
  - `shutdown()`: stops queue, cancels queued jobs, joins threads.
- `compile/executor/ChunkJobQueue.java`: `ConcurrentLinkedDeque<ChunkJob>` + `Semaphore` + `AtomicLong jobDurationSum` + `AtomicBoolean isRunning`. Important jobs → `addFirst`, else `addLast`. `stealJob(job)`: `tryAcquire` + deque `remove(job)`.
- `compile/executor/ChunkJobTyped.java`: skips if cancelled before start, discards null output (cancelled mid-run), catches `Throwable` → exceptional result, measures effort, invokes callback. The job itself is the `CancellationToken`.
- `compile/executor/ChunkJobCollector.java`: result sink; `awaitCompletion` first steals each not-yet-started job, then blocks. Optional duration budget decremented per submit.
- `compile/tasks/ChunkBuilderTask.java` (abstract): ctor `(RenderSection, int submitTime, Vector3dc absoluteCameraPos)` copies camera into absolute (double) + section-relative (float) forms. Contract: **copy all needed state on main thread at construction; execute without touching global mutable state.** `calculateEstimations(...)` precomputes size/duration/upload estimates.
- `compile/tasks/ChunkBuilderMeshingTask.java`: ctor `(RenderSection, int buildTime, Vector3dc, ChunkRenderContext, SortBehavior, boolean forceSort)`.
  - Triple loop over the 16³ section; cancellation checked per y-row and before translucent sorting.
  - Per non-air block: model via `BlockRenderer`, fluid via `FluidRenderer`, block-entity registration; `VisGraph.setOpaque(pos)` for solid-render blocks → later `resolve()` becomes section occlusion data (`BuiltSectionInfo`).
  - Face-slice culling at build time via `DefaultChunkRenderer.getVisibleFaces(camera, chunk)` → `createMesh(pass, visibleSlices, ...)`.
  - Output: `ChunkBuildOutput(render, submitTime, translucentData, BuiltSectionInfo, Map<TerrainRenderPass, BuiltSectionMeshParts>)`.
- `compile/ChunkBuildContext.java`: `ChunkBuildBuffers` + `BlockRenderCache`; `cleanup()` in `finally` after every job (per-thread reuse with reset).
- Scheduling in `RenderSectionManager`:
  - `createRebuildTask(...)`: snapshot first via `LevelSlice.prepare(level, pos, sectionCache)` → `ChunkRenderContext` (null → no task). Snapshot internals: **UNVERIFIED** (call site only).
  - `updateChunks(boolean)`: three collectors — this-frame blocking, next-frame blocking, deferred. Upload budget ≈10% of frame duration, min 2ms (`LimitedResourceBudget`/`UploadResourceBudget`).
  - Results via `ConcurrentLinkedDeque<ChunkJobResult>`; stale/duplicate filtering by `submitTime`; `regions.uploadResults(...)` uploads on main thread.
  - Task queues: `ZERO_FRAME_DEFER`, `ONE_FRAME_DEFER`, `ALWAYS_DEFER`, `INITIAL_BUILD`. Nearby rebuilds prioritized (`NEARBY_REBUILD_DISTANCE = 16²`).

**Replication sketch:** snapshot world slice (main) → mesh (workers, per-thread reusable buffers) → results queue → upload (main). Cancellation inside meshing; filter stale results by submit frame; budget worker + upload time per frame; main thread steals unstarted tasks when blocking.

### 1.2 Region buffers / ChunkRenderList / multi-draw (VERIFIED)

- `region/RenderRegion.java`:
  - Region = `8 × 4 × 8 = 256` sections (`REGION_WIDTH/HEIGHT/LENGTH`), keyed by `SectionPos.asLong(regionX, regionY, regionZ)`.
  - Per region: `RenderSection[256]`, one `ChunkRenderList`, per-pass `SectionRenderDataStorage`, per-pass cached `MultiDrawBatch`.
  - `DeviceResources`: geometry `GlBufferArena` (`REGION_SIZE * 756` vertex estimate, compact stride) + separate index arena (arena offsets are in stride units, hence separate arenas) + `GlBufferStreamer chunkFades`. Arena allocation/free-list policy: **UNVERIFIED**.
- `region/RenderRegionManager.java`: `Long2ReferenceOpenHashMap<RenderRegion>`; `StagingBuffer` (`MappedStagingBuffer` if enabled+supported, else `FallbackStagingBuffer`). `uploadResults(CommandList, Collection<BuilderTaskOutput>)` groups by region, uploads via arena, invalidates batches/VAOs on buffer change.
- `lists/ChunkRenderList.java` (one per region): `byte[256]` ×3 (geometry/sprites/entities flags) + `long[4]` geometry bitmap (+ prev-frame copy). `prepareForRender(cameraPos, ...)`: if geometry count/bitmap/clamped camera cell changed → invalidate cached batches; re-sort geometry sections back-to-front by Manhattan distance (histogram counting sort) unless added sorted.
- `DefaultChunkRenderer.java` (extends `ShaderChunkRenderer`), `render(ChunkRenderMatrices, CommandList, ChunkRenderListIterable, TerrainRenderPass, CameraTransform, FogParameters, boolean indexedRenderingEnabled, GpuSampler)`:
  - **One draw per region per pass.** Fills a cached `MultiDrawBatch` once (`addLocalIndexedDrawCommands` for translucent sorted indexes; `addSharedIndexedDrawCommands` merges contiguous facing groups), then executes.
  - `getVisibleFaces(...)`: branchless sign trick, section bounds expanded by 3 blocks, `UNASSIGNED` always included.
- `gl/device/MultiDrawBatch.java`: native arrays for `glMultiDrawElementsBaseVertex` (elementCount / baseVertex / elementPointer triples, 32-byte aligned). Executed via `DrawCommandList.multiDrawElementsBaseVertex(...)` → single `nglMultiDrawElementsBaseVertex`.
  - **VERIFIED: draws are CPU-filled-array multi-draw, NOT `glMultiDraw*Indirect`** in fetched files. Indirect usage elsewhere in branch: **UNVERIFIED** (no indirect call seen in region/renderer/device files fetched).

**Replication sketch:** pack 256 sections into one region = one vertex arena + one index arena + one VAO; per frame build one CPU multi-draw command array per region+pass (per-facing slices, block-face culling masks), cache it, invalidate on render-list change or buffer reallocation.

### 1.3 Occlusion BFS / frustum (VERIFIED)

- `occlusion/VisibilityEncoding.java`: `encode(VisibilitySet) → long`, bit `from*8+to` (36 of 64 bits used). `getConnections(long)` and `getConnections(long, incomingDir)` (mask to incoming rows, then fold) = the BFS transition function.
- `RenderSection.java`: `long visibilityData`, `int incomingDirections`, `int lastVisibleFrame` (dedup stamp), adjacent refs + `adjacentMask`.
- `occlusion/OcclusionCuller.java` — `findVisible(visitor, Viewport, searchDistance, useOcclusionCulling, frame)`:
  - BFS over `DoubleBufferedQueue<RenderSection>` (read/write flip per layer). Camera section seeded unconditionally.
  - Per node: frustum + cylindrical render-distance gate (`dx²+dz² < maxDist² && |dy| < maxDist`, closest AABB point, −1..+17 expansion); then `visitor.visit(section)`; transitions = `getConnections(visibilityData & angleMask, incomingDirs)` (or `ALL` if occlusion off) `&= outwardDirections(cameraChunk, section)` (never traverse back past camera plane) `&= adjacentMask`.
  - `visitNode`: if `lastVisibleFrame != frame` → stamp, reset incoming, enqueue; always union incoming dirs (multiple parents accumulate before processing).
  - Angle mask: dominant-axis test on camera−center deltas clears straight-through opposite pairs.
  - Post-passes: 3×3×3 loose-frustum pass around camera (oversized models); out-of-world-height diamond/spiral seeding when camera Y outside level range.
- `render/viewport/Viewport.java` + `frustum/SimpleFrustum.java`: sphere-expanded plane test — section center tested against 6 JOML planes shifted outward by padded radius (`8 + 1.125`). `testSection` checks only 5 planes (far plane skipped; render-distance bounds it — plane-5-is-far mapping **UNVERIFIED**, inferred from comment). `isBoxVisibleLooser` uses larger margin for nearby pass.
- Fallback: if camera section absent (`isOutOfGraph`), `RenderSectionManager` uses `TreeSectionCollector` + `RemovableMultiForest.traverse(...)` instead of BFS. Traversal internals: **UNVERIFIED**.
- `useOcclusionCulling`: false if spectator inside solid block, else `Minecraft.smartCull`. Search distance may be fog-clamped when fog alpha == 1.0.

**Replication sketch:** per-section 6×6 directional visibility bitset computed at mesh time from opaque-block flood fill (own implementation, not vanilla `VisGraph` copy); per frame BFS from camera section, transitions = incoming-rows ∪ outgoing-dirs, angle-culled, outward-only; gate every node with cylindrical distance + sphere-expanded frustum; frame-stamp dedup with incoming accumulation; handle camera-outside-world + 3×3×3 loose pass.

### 1.4 Mixin surface in Sodium 1.21.11/stable (VERIFIED — file paths only)

From GitHub tree of `1.21.11/stable` (`common/.../mixin/`), the vanilla-integration touchpoints Sodium uses include:
`core/render/world/LevelRendererMixin`, `core/render/world/GameRendererMixin`, `core/render/frustum/FrustumMixin`, `core/render/immediate/consumer/BufferBuilderMixin`, `core/render/world/ChunkSectionsToRenderMixin`, `core/render/world/RenderBuffersMixin`, `core/render/world/FogRendererMixin`, `features/gui/hooks/debug/...`, `workarounds/context_creation/RenderSystemMixin`, `workarounds/event_loop/RenderSystemMixin`, plus `fabric/.../LevelSliceMixin`.

Use as a checklist of *area names*, not as code to copy. Exact injection points/handler signatures for novarender must be derived from vanilla 1.21.11 classes (Yarn/Mojang mappings in the loom workspace) — **UNVERIFIED** until scaffolded.

### 1.5 UNVERIFIED Sodium areas (probe before replicating faithfully)

- `GlBufferArena` allocation policy; `LevelSlice.prepare` snapshot copy semantics; `RemovableMultiForest.traverse` fallback; `GraphDirectionSet` internals; `DoubleBufferedQueue` details; any `*Indirect` draw usage elsewhere; exact staging-buffer flip mechanics.

---

## 2. Exact Fabric versions for Minecraft 1.21.11 (VERIFIED)

Minecraft 1.21.11 is real: release `2025-12-09T12:23:30Z` in Mojang manifest
(https://piston-meta.mojang.com/mc/game/version_manifest_v2.json); Fabric Meta lists `"1.21.11", stable:true`
(https://meta.fabricmc.net/v2/versions/).

| Component | Version | Evidence |
|---|---|---|
| Minecraft | `1.21.11` | Mojang version_manifest_v2.json (above) |
| Fabric Loader | `0.20.1` (current stable; `0.18.2` at launch 2025-12-09) | https://meta.fabricmc.net/v2/versions/loader/1.21.11 ; https://maven.fabricmc.net/net/fabricmc/fabric-loader/ ; https://api.github.com/repos/FabricMC/fabric-loader/releases |
| Yarn | `1.21.11+build.6` | https://meta.fabricmc.net/v2/versions/yarn/1.21.11 ; https://maven.fabricmc.net/net/fabricmc/yarn/maven-metadata.xml (`<latest>1.21.11+build.6</latest>`) |
| Fabric API | `0.141.7+1.21.11` (latest `+1.21.11` build) | https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml ; https://api.github.com/repos/FabricMC/fabric-api/releases/tags/0.141.7+1.21.11 |
| Fabric Loom | `1.20-SNAPSHOT` via plugin `net.fabricmc.fabric-loom-remap` | https://raw.githubusercontent.com/FabricMC/fabric-example-mod/1.21.11/gradle.properties ; https://github.com/FabricMC/fabric-loom/releases |

Recommended pin set (VERIFIED against example-mod `1.21.11` branch, re-fetched this session):

```properties
minecraft_version=1.21.11
loader_version=0.20.1
loom_version=1.20-SNAPSHOT      # plugin: net.fabricmc.fabric-loom-remap
yarn_version=1.21.11+build.6    # only if using Yarn mappings
fabric_api_version=0.141.7+1.21.11
```

Cautions:
- Current example-mod template uses `mappings loom.officialMojangMappings()` (build.gradle, https://raw.githubusercontent.com/FabricMC/fabric-example-mod/1.21.11/build.gradle) — i.e. Mojang mappings, not Yarn. Pick one mapping set consistently; do not mix names across sets.
- Loom release notes say 1.21.11 is expected to be the last obfuscated version (https://github.com/FabricMC/fabric-loom/releases) — **UNVERIFIED** beyond that quote; expect mapping/plugin churn right after 1.21.11. Pin exact versions; do not float `SNAPSHOT` in reproducible builds once scaffold is frozen (note the tension: template itself pins `1.20-SNAPSHOT`).
- Old maven coordinate `net.fabricmc:fabric-loom` metadata is stale/frozen; use the Gradle plugin version above.

---

## 3. Vanilla render pipeline changes ~1.21.x affecting mixins

Method: Yarn tiny mappings diffed directly (`1.21.4+build.8` vs `1.21.5+build.1` vs `1.21.11+build.6`, fetched from maven.fabricmc.net yarn artifacts). Class-presence claims = VERIFIED by mapping content; *when/why* narrative beyond presence = marked.

### 3.1 The 1.21.5 pipeline break (VERIFIED presence)

| Class/family | 1.21.4 yarn | 1.21.5 yarn | 1.21.11 yarn |
|---|---|---|---|
| `net.minecraft.client.gl.RenderPipelines` | absent | present | present |
| `com.mojang.blaze3d.pipeline.RenderPipeline` (+`Builder`) | absent (no `RenderPipeline*` classes) | present | present (+`UniformDescription` inner in 1.21.11) |
| `com.mojang.blaze3d.systems.GpuDevice` | absent | present | present |
| `com.mojang.blaze3d.systems.CommandEncoder` | absent | present | present (+`client.gl.GlCommandEncoder` impl) |
| `com.mojang.blaze3d.vertex.VertexFormat` | still `client.render.VertexFormat` | moved to `blaze3d.vertex` | same |
| `client.render.BufferBuilder` | present | present | present |

Evidence URLs: https://maven.fabricmc.net/net/fabricmc/yarn/1.21.4+build.8/yarn-1.21.4+build.8-tiny.gz · https://maven.fabricmc.net/net/fabricmc/yarn/1.21.5+build.1/yarn-1.21.5+build.1-tiny.gz · https://maven.fabricmc.net/net/fabricmc/yarn/1.21.11+build.6/yarn-1.21.11+build.6-tiny.gz

Interpretation (INFERRED from the class surface, standard 1.21.5 overhaul): vanilla replaced the old `RenderLayer`+`ShaderProgram` immediate-mode setup with a declarative **render-pipeline** system (`RenderPipeline` builder → compiled pipeline; `RenderPipelines` registry of stock pipelines) executed through a device abstraction (`GpuDevice` / `CommandEncoder`, GL impl in `GlCommandEncoder`). Exact snapshot/changelog attribution (which snapshot introduced it): **UNVERIFIED** — minecraft.wiki returned 403 this session; verify against Mojang snapshot notes before citing a date.

### 3.2 Practical mixin implications for 1.21.11 (mix with above)

- **Do not target pre-1.21.5 shader hooks.** `GameRenderer`/shader-program-apply mixins written for ≤1.21.4 will not apply; terrain rendering now flows through `RenderPipelines` (stock terrain pipelines) + `GpuDevice`/`CommandEncoder` draw submission. Custom terrain passes should register/use `RenderPipeline`s or bypass via own GL draws (Sodium-style `MultiDrawBatch`, §1.2) — which is why Sodium 1.21.11 carries `GlCommandEncoderAccessor`-style accessors (file path VERIFIED in §1.4; injection details UNVERIFIED).
- **Vertex format moved package:** `net.minecraft.client.render.VertexFormat` → `com.mojang.blaze3d.vertex.VertexFormat`; `BufferBuilder` stayed in `client.render`. Any mixin/accessor referencing the old `VertexFormat` path breaks at compile/apply time.
- **1.21.11 additions seen in mappings:** `RenderPipeline$UniformDescription`, `client.gl.GpuDeviceInfo` (capability probe: `requiresRecreateOnUploadToBuffer`, `shouldDisableArbDirectAccess` methods seen in tiny mappings). Semantics beyond names: **UNVERIFIED**.
- **Chunk classes present in 1.21.11 yarn:** `client.render.chunk.ChunkRendererRegion`, `ChunkRendererRegionBuilder` (VERIFIED class names). Vanilla chunk rebuild/render entry points for novarender mixins must be confirmed against the decompiled/loom workspace classes (`LevelRenderer`, `GameRenderer`) during scaffolding — exact method signatures: **UNVERIFIED** here.
- **Mapping-system warning (ties to §2):** 1.21.11 template defaults to `loom.officialMojangMappings()`; if novarender pins Yarn instead, all names above are Yarn names. Mixing Mojang-mapped names into Yarn mixins (or vice versa) is the #1 expected apply-failure mode. Pick one set at scaffold time.

### 3.3 What to probe first in scaffold

1. `RenderPipelines` static fields for terrain/translucent pipelines (names + registration order).
2. `GpuDevice`/`CommandEncoder` lifecycle: who creates the encoder per frame, where `GlCommandEncoder` casts are safe.
3. `LevelRenderer.render` / `GameRenderer.render` HEAD/TAIL injection points vs Sodium's equivalent areas (§1.4 list) — derive from vanilla bytecode, record in `docs/` before writing mixins.

---

## 4. Licensing — reimplement ideas, don't copy Sodium code (VERIFIED)

- **Sodium `dev` branch (and `1.21.11/stable` LICENSE.md): PolyForm Shield 1.0.0**, not MIT/Apache.
  - https://raw.githubusercontent.com/CaffeineMC/sodium/dev/LICENSE.md — header `# PolyForm Shield License 1.0.0`.
  - README: “the content of this repository is provided under the Polyform Shield 1.0.0 license by JellySquid” (https://raw.githubusercontent.com/CaffeineMC/sodium/dev/README.md), except third-party notices (`thirdparty/NOTICE.txt` — **UNVERIFIED**, fetch before using anything from the repo).
- **Critical clause — Noncompete** (verbatim from fetched LICENSE.md):
  > “Any purpose is a permitted purpose, except for providing any product that competes with the software or any product the licensor or any of its affiliates provides using the software.”
  > “Goods and services compete even when they provide functionality through different kinds of interfaces or for different technical platforms… If you market a product as a practical substitute for the software… it definitely competes.”
  
  Practical effect: **copying Sodium code into/distributing it as a competing Minecraft rendering mod is not licensed** — separate written permission from JellySquid/CaffeineMC would be needed. Internal/non-competing use is the licensed lane.
- **Clean-room distinction (general principle):** copyright protects *expression* (code text, structure, comments, assets), not functional ideas/algorithms/architecture — “mesh chunks on worker threads”, “BFS occlusion from camera section”, “sort transparent sections back-to-front”. novarender practice: write from functional spec/behavioral notes (like §1), don't copy/adapt source text, identifiers beyond API-forced names, comments, file/class layouts, or assets; keep research notes showing independent design. Similarity forced by Minecraft/Fabric APIs (Yarn/Mojang class names) is interface, not Sodium expression. (General info, not legal advice.)
- **Fabric API: Apache-2.0** (https://raw.githubusercontent.com/FabricMC/fabric/1.21/LICENSE). Copying/redistributing code: include license, retain notices, mark modified files (§4). Using as a normal dependency is the low-friction case.
- **Yarn mappings: CC0 1.0** on the `1.21` branch (https://raw.githubusercontent.com/FabricMC/yarn/1.21/LICENSE; README: “free for everyone to use under the Creative Commons Zero license”). No attribution/share-alike required for mappings themselves. Other branches **UNVERIFIED**.
- **Trademark/naming:** don't brand the mod “Sodium” or imply endorsement. PolyForm grants no trademark rights (“These terms do not imply any other licenses”); Apache-2.0 §6 and CC0 §4a similarly withhold trademark grants. Descriptive “inspired by Sodium's approach” compatibility notes are the customary-use lane.
- Older Sodium tags may carry different licenses — **UNVERIFIED**; the license of the exact version consulted controls.

---

## Sources index

- Sodium branches/tree: https://api.github.com/repos/CaffeineMC/sodium/branches?per_page=100 · https://github.com/CaffeineMC/sodium/tree/1.21.11/stable
- Sodium license: https://raw.githubusercontent.com/CaffeineMC/sodium/dev/LICENSE.md · https://polyformproject.org/licenses/shield/1.0.0
- Fabric Meta: https://meta.fabricmc.net/v2/versions/ · /v2/versions/loader/1.21.11 · /v2/versions/yarn/1.21.11
- Fabric maven: https://maven.fabricmc.net/net/fabricmc/yarn/maven-metadata.xml · /net/fabricmc/fabric-loader/ · /net/fabricmc/fabric-api/fabric-api/maven-metadata.xml
- Example mod 1.21.11: https://raw.githubusercontent.com/FabricMC/fabric-example-mod/1.21.11/gradle.properties · build.gradle
- Mojang manifest: https://piston-meta.mojang.com/mc/game/version_manifest_v2.json
- Fabric API license: https://raw.githubusercontent.com/FabricMC/fabric/1.21/LICENSE · Yarn license: https://raw.githubusercontent.com/FabricMC/yarn/1.21/LICENSE
