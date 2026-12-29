# NovaRender

Fast Minecraft chunk rendering for Fabric 1.21.11 — chunk culling, fast
meshing and region-buffer uploads, aiming for Sodium-class FPS. Client-only.

## Build

Requires a working JDK 21 on `JAVA_HOME`/`PATH` (the build sets
`options.release = 21`).

```powershell
.\gradlew.bat build
.\gradlew.bat runClient
```

## Versions (verified 2026-12-29, not guessed)

| Component | Version | Evidence |
|---|---|---|
| Minecraft | `1.21.11` | `meta.fabricmc.net/v2/versions/game` → stable `1.21.11` |
| Yarn mappings | `1.21.11+build.6` | `meta.fabricmc.net/v2/versions/yarn/1.21.11` → build 6, stable |
| Fabric Loader | `0.20.1` | `meta.fabricmc.net/v2/versions/loader/1.21.11` → first/stable entry; also `maven.fabricmc.net/.../fabric-loader/maven-metadata.xml` |
| Loom (plugin `net.fabricmc.fabric-loom-remap`) | `1.20.2` | `maven.fabricmc.net/.../fabric-loom-remap/.../maven-metadata.xml` lists `1.20.2`; pinned release instead of the template's moving `1.20-SNAPSHOT` (same-day 2026-12-12 build) |
| Fabric API | `0.141.7+1.21.11` | `maven.fabricmc.net/.../fabric-api/maven-metadata.xml`; Modrinth `fabric-api` latest release for game `1.21.11` |
| Gradle wrapper | `9.9.4` | copied from the official `FabricMC/fabric-example-mod` branch `1.21.11` |
| Java | `21` | `build.gradle` `sourceCompatibility`/`options.release`; `fabric.mod.json` requires `>=21` |

Scaffold structure derived from the official
`FabricMC/fabric-example-mod` branch `1.21.11` (split main/client source
sets), with two deliberate deviations recorded in `build.gradle` /
`gradle.properties`: Yarn mappings (project code targets yarn names, not
Mojang mappings) and the pinned Loom release above.

## Layout

- `src/main/java/com/novarender/` — common code. So far: `mesh/`
  (section meshing), `engine/` (chunk task scheduling), `render/cull/`,
  `render/gl/` (region buffers / GL device). Owned by the meshing and
  GL-pipeline workstreams — scaffold (this file's author) does not edit them.
- `src/client/java/com/novarender/client/NovaRenderClient.java` — client
  entrypoint stub with `TODO(render)` plug-in points.
- `src/main/resources/fabric.mod.json` — mod id `novarender`, client env.
- `src/main/resources/novarender.mixins.json`,
  `src/client/resources/novarender.client.mixins.json` — empty mixin
  config skeletons; register mixins in
  `com.novarender.mixin` / `com.novarender.client.mixin`.

## TODO(render)

- Wire scheduler → mesher → GL upload in `NovaRenderClient` (see stubs there).
- Register chunk-render/culling mixins in `novarender.client.mixins.json`.
- Add an access widener (`loom.accessWidenerPath` is commented out in
  `build.gradle`) only if a mixin actually needs one.
- Trim the full `fabric-api` dependency to the modules actually used.
- Dependency-free self-tests live in `src/test/java/com/novarender/...`
  (`*SelfTest` classes with `main`, no JUnit).
