/**
 * Chunk meshing engine: turns one 16x16x16 section (plus a 1-block halo)
 * into compact, layer-separated vertex/index buffers. Pure Java — no
 * Minecraft types anywhere in this package, so it compiles and unit-tests
 * standalone and runs on worker threads.
 *
 * <h2>Pipeline</h2>
 * <ol>
 *   <li>On the Minecraft thread, adapt world/chunk access to
 *       {@link com.novarender.mesh.SectionSampler} and call
 *       {@link com.novarender.mesh.SectionSnapshot#capture}
 *       (18^3 = 5832 lookups, immutable afterwards).</li>
 *   <li>On a worker thread, {@link com.novarender.mesh.SectionMeshBuilder}
 *       builds a {@link com.novarender.mesh.SectionMesh}.</li>
 *   <li>The render thread uploads per-layer arrays
 *       ({@code vertexArray()}/{@code indexArray()}) with the layout in
 *       {@link com.novarender.mesh.VertexFormat} and draws uint32-indexed.</li>
 * </ol>
 *
 * <h2>What the builder guarantees</h2>
 * <ul>
 *   <li>Hidden faces between two opaque blocks are culled, including
 *       across section borders (halo) and against translucent blocks
 *       (opaque neighbour still culls); glass-on-glass faces (same
 *       translucent material id) are culled.</li>
 *   <li>Solid / cutout / translucent faces land in separate
 *       {@link com.novarender.mesh.LayerMesh} buffers.</li>
 *   <li>Greedy rectangle merging (default on) merges only faces with equal
 *       tile, tint, packed light and layer — never across a light step.
 *       A uniformly lit solid section meshes to 6 quads.</li>
 *   <li>Per-vertex AO (side/corner occupancy in the neighbour layer, only
 *       opaque blocks occlude) with diagonal flipping; face shade and
 *       block+sky light are baked into the light word. Toggle via
 *       {@link com.novarender.mesh.MeshOptions}.</li>
 *   <li>UVs are final atlas UVs (square {@link com.novarender.mesh.AtlasGrid},
 *       row 0 at texture top), so merged quads sample correctly without
 *       shader-side fract().</li>
 * </ul>
 *
 * <h2>Integrating from Fabric (Architect/Mixer)</h2>
 * Implement {@code SectionSampler} in the integration package over the live
 * chunk section (names below are 1.21.11 Mojang-mapping names — verify
 * against the scaffold's mappings before compiling that one class):
 * <pre>{@code
 * class McSectionSampler implements SectionSampler {
 *     private final LevelChunkSection[] sections; // 3x3 neighbourhood
 *     private final BlockPos origin;              // section block origin
 *
 *     public MeshBlockInfo infoAt(int x, int y, int z) {
 *         BlockState state = getBlockState(origin.offset(x, y, z));
 *         if (state.isAir()) return MeshBlockInfo.AIR;
 *         // map: state.getRenderShape()/isOpaque fields -> opaque/layer,
 *         // state -> atlas tile per face, biome colour -> tint, material -> id
 *     }
 *     public int lightAt(int x, int y, int z) {
 *         return LightPack.pack(blockLight, skyLight); // from light engines
 *     }
 * }
 * }</pre>
 * That adapter is deliberately <em>outside</em> this package: if mappings
 * differ, only it changes. Everything here compiles with plain
 * {@code javac} (Java 21) with no Minecraft/Fabric on the classpath.
 *
 * <h2>Tests</h2>
 * {@code MeshSelfTest} (src/test/java/com/novarender/mesh) is a dependency-free
 * main-method harness: javac the main+test sources together and run it.
 * If the scaffold's test source set differs, move it or convert it to JUnit —
 * it only uses the public API above.
 */
package com.novarender.mesh;
