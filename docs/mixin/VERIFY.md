# novarender mixins — target verification (Mixer Milo, task 437f5167)

All names below are **yarn 1.21.11+build.6** (stable) for Minecraft
**1.21.11**, verified by downloading the official mappings jar
`net.fabricmc:yarn:1.21.11+build.6` from `maven.fabricmc.net` and parsing
`mappings/mappings.tiny` (105,253 lines). Nothing here is from memory of
older versions. `requireAnnotations:true` + `defaultRequire:1` in the
mixin configs mean a wrong target fails the build/run loudly instead of
silently no-opping — re-run `./gradlew build` after touching any name.

## Design contract

`src/main/java/com/novarender/NovaRenderConfig.java` is the master flag
(`config/novarender.properties`, key `novarender.enabled`, default
`true`). Every mixin early-returns when disabled. Even when enabled,
every hook is an **observer that never cancels vanilla** today, except
`ChunkBuilderMixin#rebuild` which cancels only if the engine seam
`novarender$tryHandleRebuild(...)` returns `true` — currently a stub
returning `false`, so vanilla meshing+upload always runs. Result:
mod disabled OR engine broken => vanilla renders exactly as without the
mod. Replacing a hook with real engine behaviour must preserve that
fallback (see per-file TODOs).

Note on names: 1.21.11 has **no `LevelRenderer` class** in yarn — the
renderer is `net.minecraft.client.render.WorldRenderer`
(intermediary `class_761`, obfuscated owner `hoh`). Older
`LevelRenderer` names (pre-1.21.2-era mappings) must not be used.
`GameRenderer.renderWorld` (`method_3188`) drives `WorldRenderer`, but
the chunk hooks live in `WorldRenderer`/`ChunkBuilder`, so no
`GameRenderer` mixin is registered (listed unverified/for-reference
below only).

## VERIFIED targets (from yarn 1.21.11+build.6 tiny file)

| Yarn class | Target method (yarn name) | Intermediary | Descriptor (obfuscated) | Used by |
|---|---|---|---|---|
| `net.minecraft.client.render.WorldRenderer` | `updateChunks(Camera)` | `method_3269` | `(Lger;)V` | `WorldRendererMixin` HEAD |
| `net.minecraft.client.render.WorldRenderer` | `getChunkBuilder()` | `method_34810` | `()Lhts;` | `WorldRendererMixin` HEAD (observed, unused) |
| `net.minecraft.client.render.chunk.ChunkBuilder` | `rebuild(BuiltChunk, ChunkRendererRegionBuilder)` | `method_3627` | `(Lhts$a;Lhtm;)V` | `ChunkBuilderMixin` HEAD, cancellable |
| `net.minecraft.client.render.chunk.ChunkBuilder` | `upload()` | `method_22761` | `()V` | `ChunkBuilderUploadMixin` HEAD |
| `net.minecraft.client.render.chunk.ChunkBuilder$BuiltChunk` | `scheduleRebuild(ChunkRendererRegionBuilder)` | `method_22777` | `(Lhtm;)V` | `BuiltChunkMixin` HEAD |
| `net.minecraft.client.render.chunk.ChunkBuilder$BuiltChunk` | `uploadLayer(Map, ChunkRenderData)` | `method_72050` | `(Ljava/util/Map;Lhtl;)Ljava/util/concurrent/CompletableFuture;` | `BuiltChunkUploadMixin` HEAD, cancellable |

Supporting verified facts used in signatures:

- `ChunkBuilder$BuiltChunk` = `class_846$class_851` (owner `hts$a`);
  `ChunkBuilder` = `class_846` (`hts`); `WorldRenderer` = `class_761`
  (`hoh`); `GameRenderer` = `class_757` (`hob`).
- `ChunkRendererRegion` = `class_853` (`htn`); the type in
  `rebuild`'s and `scheduleRebuild(Region)`'s descriptors is `Lhtm;` =
  `net/minecraft/client/render/chunk/ChunkRendererRegionBuilder`
  (`class_6850`) — descriptor-resolved against the tiny file
  (`method_3627`, `method_22777`, `method_22781` all `(Lhtm;)` variants).
  Mixin handlers are therefore typed `ChunkRendererRegionBuilder`
  (fixed pre-push, task 444de01b; compile-verified in CI run
  52466034616); using `ChunkRendererRegion` there would not have
  matched the descriptor.
- `uploadLayer`'s second param `Lhtl;` =
  `net/minecraft/client/render/chunk/ChunkRenderData`
  (`class_11516`) — verified by class line
  `CLASS htl net/minecraft/class_11516 net/minecraft/client/render/chunk/ChunkRenderData`.
  (An earlier draft wrongly used `VertexFormat`; do not reintroduce it.)
- Overload disambiguation (all verified, do not confuse):
  `BuiltChunk#scheduleRebuild(ChunkRendererRegion)` = `method_22777`
  `(Lhtm;)V` vs `BuiltChunk#scheduleRebuild(boolean)` = `method_3654`
  `(Z)V` vs `BuiltChunk#rebuild(ChunkRendererRegion)` = `method_22781`
  `(Lhtm;)V`. `BuiltChunkMixin` uses the explicit descriptor
  `scheduleRebuild(Lnet/minecraft/client/render/chunk/ChunkRendererRegion;)V`.
- `WorldRenderer` fields verified: `chunkBuilder` (`field_45614`,
  `Lhts;`), `builtChunks` (`field_45616`). Not field-mixed today.

## VERIFIED but NOT hooked (available for the engine step)

From the same yarn file — real, but deliberately not targeted yet:

- `WorldRenderer#reload()` `method_3279` `()V`;
  `addBuiltChunk(BuiltChunk)` `method_38550`;
  `getBuiltChunks()` `method_62220`;
  `scheduleChunkRender(int,int,int,boolean)` `method_3295`;
  `setupFrustum(Matrix4f,Matrix4f,?)` `method_32133`;
  `renderMain(...)` `method_62202`, `render(...)` `method_22710`.
- `ChunkBuilder#scheduleRunTasks()` `method_22763`.
- `BuiltChunk#createRebuildTask(ChunkRendererRegionBuilder)`
  `method_3674`; `rebuild(ChunkRendererRegionBuilder)` `method_22781`;
  `scheduleSort(ChunkBuilder)` `method_22773`; `cancelRebuild()`
  `method_3662`; `needsRebuild()` `method_3672`;
  `uploadIndices(ChunkRenderData,?,BlockRenderLayer)` `method_68531`.
- `BuiltChunkStorage#scheduleRebuild(int,int,int,boolean)`
  `method_16040` `(IIIZ)V` (storage-level bulk scheduling).
- `GameRenderer#renderWorld(Camera)` `method_3188` `(Lgez;)V` and
  `render(float,boolean)` `method_3192` — frame entry points, only
  needed if the engine wants a pre-`WorldRenderer` hook.

## UNVERIFIED / intentionally not used

- `LevelRenderer` — **does not exist** in yarn 1.21.11 (see above). Any
  Sodium-era (≤1.21.1) target named `LevelRenderer` must be re-derived
  against `WorldRenderer` before use here.
- `RenderSystem#isOnRenderThread` / `recordRenderCall` — not found
  under those yarn names in `com/mojang/blaze3d/systems/RenderSystem`
  in 1.21.11+build.6; do not call them from mixins until re-verified
  in the loom-remapped sources. (Thread-affinity checks, when needed,
  should use Minecraft's own render-thread flag instead.)
- `uploadLayer`'s `Map` generics: descriptor verified. **Update
  (444de01b): compile-verified by CI run 52466034616**
  (https://github.com/lycuongmc09-crypto/novarender/actions/runs/52466034616):
  `:compileJava` PASSED and `:compileClientJava` PASSED with all five
  mixin handlers at their yarn descriptors, so all handler signatures
  (incl. `ChunkRendererRegionBuilder` params) compile against
  loom-remapped yarn sources. That run's only failure was `:test`
  ("no tests discovered", Gradle `failOnNoDiscoveredTests`) — a
  scaffold/test-config issue, not a mixin failure. Runtime/client-run
  proof of injection remains pending (no game launch in CI).

## Files

- Flag: `src/main/java/com/novarender/NovaRenderConfig.java` (main
  source set; deliberately MC-class-free).
- Mixins (client source set, package `com.novarender.client.mixin`,
  registered in `src/client/resources/novarender.client.mixins.json`;
  `src/main/resources/novarender.mixins.json` stays empty — this mod is
  client-only):
  `WorldRendererMixin`, `ChunkBuilderMixin`, `BuiltChunkMixin`,
  `ChunkBuilderUploadMixin`, `BuiltChunkUploadMixin`. One mixin class
  targets one class, hence the Upload split.

## Re-verification commands

```powershell
# 1) yarn tiny file (official maven)
Invoke-WebRequest https://maven.fabricmc.net/net/fabricmc/yarn/1.21.11+build.6/yarn-1.21.11+build.6.jar -OutFile yarn.jar
#    then jar tf / read mappings/mappings.tiny and grep the names above.

# 2) build (fails loudly on any bad target thanks to requireAnnotations)
.\gradlew.bat build --console=plain
```

Build environment caveat (2026-12-29, verified): the milestone check
(`gradle build novarender`, approved) ran and failed in 335 ms with
`ERROR: JAVA_HOME is set to an invalid directory:
C:\Program Files\Java\jdk-21` — before any compilation. Diagnosis:
`C:\Program Files\Java` does not exist on this box (registry
`HKLM\SOFTWARE\JavaSoft\JDK\21.0.9\JavaHome` still points there);
the only `java.exe` present is the Oracle `javapath` shim
(`...\javapath\java.exe` -> `javapath_target_2123406`), which is a
flat shim dir (no `bin\`), exits `-1073740791` (0xC0000409) even for
`-version`, and is not a valid `JAVA_HOME`. No other JDK was found
under `C:\Program Files`, `C:\Tools`, `%LOCALAPPDATA%\Programs`, or
`%USERPROFILE%\.gradle\jdks` (absent). Until a real JDK 21+ home
(directory containing `bin\java.exe`) is installed/pointed to, the
build cannot compile — fix the environment, not the mappings, then
re-run `.\gradlew.bat build` to promote the two compile-pending
handler signatures (above) to verified.
