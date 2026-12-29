package com.novarender.mesh;

import java.util.EnumMap;

/**
 * Builds one section's mesh from an immutable {@link SectionSnapshot}.
 * Stateless and safe to share across worker threads (all build state is
 * local to one {@link #build} call); snapshot capture stays on the
 * sampler's thread — see {@link SectionSampler}.
 *
 * <p>Algorithm, per face direction and per 16x16 slice perpendicular to it:
 * <ol>
 *   <li>Mark visible faces. A face is culled when the neighbour is opaque,
 *       or when both blocks are translucent with the same non-zero
 *       material id (glass-on-glass).</li>
 *   <li>Greedy-merge (when enabled): grow rectangles of faces with equal
 *       (tile, tint, packed light, layer). Light equality is required —
 *       a merged quad has only four corners, so merging across a light
 *       step would smear it. AO is evaluated at the rectangle corners
 *       from the real neighbour occupancy (see below), so AO smooths
 *       across a merged run exactly like vanilla-style vertex AO does
 *       across a face; use {@code greedyMerge=false} for exact per-face
 *       AO while debugging.</li>
 *   <li>Emit one quad per rectangle (4 verts, 6 indices, CCW from outside),
 *       flipping the diagonal when the AO sums favour it.</li>
 * </ol>
 *
 * <p>AO per vertex: in the neighbour layer in front of the face, sample the
 * two side cells and the corner cell at that vertex. Level =
 * {@code side1 && side2 ? 0 : 3 - (side1 + side2 + corner)} (opaque counts).
 * Only opaque blocks occlude.
 */
public final class SectionMeshBuilder {

    public SectionMesh build(SectionPos origin, SectionSnapshot snapshot,
                             AtlasGrid atlas, MeshOptions options) {
        Worker worker = new Worker(snapshot, atlas, options);
        worker.run();
        return new SectionMesh(origin, worker.layers);
    }

    // ------------------------------------------------------------------ worker

    private static final class Worker {
        private final SectionSnapshot snapshot;
        private final AtlasGrid atlas;
        private final MeshOptions options;
        final EnumMap<RenderLayer, LayerMesh> layers = new EnumMap<>(RenderLayer.class);

        // Scratch coordinate triplets, reused within this single build.
        private final int[] block = new int[3];
        private final int[] neighbour = new int[3];
        private final int[] pos = new int[3];
        private final int[] cornerBlock = new int[3];
        private final int[] aoCell = new int[3];

        Worker(SectionSnapshot snapshot, AtlasGrid atlas, MeshOptions options) {
            this.snapshot = snapshot;
            this.atlas = atlas;
            this.options = options;
            for (RenderLayer layer : RenderLayer.values()) layers.put(layer, new LayerMesh());
        }

        void run() {
            for (FaceId face : FaceId.values()) {
                for (int slice = 0; slice < 16; slice++) {
                    buildSlice(face, slice);
                }
            }
        }

        private void buildSlice(FaceId face, int slice) {
            // Per-cell records over the 16x16 (a,b) grid, index = b*16 + a.
            boolean[] present = new boolean[256];
            int[] tiles = new int[256];
            int[] tints = new int[256];
            int[] lights = new int[256];
            int[] layerOrd = new int[256];
            MeshBlockInfo[] cellInfos = new MeshBlockInfo[256];

            for (int b = 0; b < 16; b++) {
                for (int a = 0; a < 16; a++) {
                    block[face.normalAxis] = slice;
                    block[face.aAxis] = a;
                    block[face.bAxis] = b;
                    MeshBlockInfo info = snapshot.infoAt(block[0], block[1], block[2]);
                    if (info.air) continue;
                    neighbour[0] = block[0] + face.dx;
                    neighbour[1] = block[1] + face.dy;
                    neighbour[2] = block[2] + face.dz;
                    MeshBlockInfo n = snapshot.infoAt(neighbour[0], neighbour[1], neighbour[2]);
                    if (!faceVisible(info, n)) continue;

                    int i = b * 16 + a;
                    present[i] = true;
                    tiles[i] = info.tileFor(face);
                    tints[i] = info.tintFor(face);
                    lights[i] = snapshot.lightAt(block[0], block[1], block[2]);
                    layerOrd[i] = info.layer.ordinal();
                    cellInfos[i] = info;
                }
            }

            if (!options.greedyMerge()) {
                for (int b = 0; b < 16; b++) {
                    for (int a = 0; a < 16; a++) {
                        if (present[b * 16 + a]) {
                            emitQuad(face, slice, a, a + 1, b, b + 1, cellInfos[b * 16 + a]);
                        }
                    }
                }
                return;
            }

            boolean[] visited = new boolean[256];
            for (int b = 0; b < 16; b++) {
                for (int a = 0; a < 16; a++) {
                    int i = b * 16 + a;
                    if (!present[i] || visited[i]) continue;

                    int width = 1;
                    while (a + width < 16) {
                        int j = b * 16 + a + width;
                        if (!present[j] || visited[j] || !sameKey(i, j, tiles, tints, lights, layerOrd)) break;
                        width++;
                    }
                    int height = 1;
                    growHeight: while (b + height < 16) {
                        for (int da = 0; da < width; da++) {
                            int j = (b + height) * 16 + a + da;
                            if (!present[j] || visited[j] || !sameKey(i, j, tiles, tints, lights, layerOrd)) {
                                break growHeight;
                            }
                        }
                        height++;
                    }
                    for (int db = 0; db < height; db++) {
                        for (int da = 0; da < width; da++) visited[(b + db) * 16 + a + da] = true;
                    }
                    emitQuad(face, slice, a, a + width, b, b + height, cellInfos[i]);
                }
            }
        }

        private static boolean sameKey(int i, int j, int[] tiles, int[] tints, int[] lights, int[] layerOrd) {
            return tiles[i] == tiles[j] && tints[i] == tints[j]
                    && lights[i] == lights[j] && layerOrd[i] == layerOrd[j];
        }

        private static boolean faceVisible(MeshBlockInfo info, MeshBlockInfo neighbour) {
            if (neighbour.opaque && !neighbour.air) return false;
            if (info.layer == RenderLayer.TRANSLUCENT
                    && neighbour.layer == RenderLayer.TRANSLUCENT
                    && info.materialId != 0
                    && info.materialId == neighbour.materialId) {
                return false;
            }
            return true;
        }

        /**
         * Emit one quad. {@code a0..a1}/{@code b0..b1} are ranges along the
         * face's winding tangents; corners are (a0,b0),(a1,b0),(a1,b1),(a0,b1).
         */
        private void emitQuad(FaceId face, int slice, int a0, int a1, int b0, int b1,
                              MeshBlockInfo representative) {
            RenderLayer layer = representative.layer;
            LayerMesh mesh = layers.get(layer);
            int plane = slice + (face.component(face.normalAxis) > 0 ? 1 : 0);

            int[] rectLo = new int[3];
            rectLo[face.normalAxis] = plane;
            rectLo[face.aAxis] = a0;
            rectLo[face.bAxis] = b0;

            int base = mesh.vertexCount();
            int[] ao = new int[4];

            for (int corner = 0; corner < 4; corner++) {
                boolean maxA = corner == 1 || corner == 2;
                boolean maxB = corner >= 2;
                int aVal = maxA ? a1 : a0;
                int bVal = maxB ? b1 : b0;

                pos[face.normalAxis] = plane;
                pos[face.aAxis] = aVal;
                pos[face.bAxis] = bVal;

                cornerBlock[face.normalAxis] = slice;
                cornerBlock[face.aAxis] = maxA ? a1 - 1 : a0;
                cornerBlock[face.bAxis] = maxB ? b1 - 1 : b0;

                MeshBlockInfo cornerInfo =
                        snapshot.infoAt(cornerBlock[0], cornerBlock[1], cornerBlock[2]);
                int tile = cornerInfo.tileFor(face);

                float atlasU = atlas.u0(tile)
                        + (pos[face.uAxis] - rectLo[face.uAxis]) * (atlas.u1(tile) - atlas.u0(tile));
                float atlasV = atlas.v0(tile)
                        + (pos[face.vAxis] - rectLo[face.vAxis]) * (atlas.v1(tile) - atlas.v0(tile));

                int packedLight = snapshot.lightAt(cornerBlock[0], cornerBlock[1], cornerBlock[2]);
                int aoLevel = aoLevel(face, maxA ? 1 : -1, maxB ? 1 : -1);
                ao[corner] = aoLevel;
                int shade255 = options.faceShade() ? Math.round(face.faceShade * 255f) : 255;

                mesh.addVertex(
                        VertexFormat.packPos(pos[0], pos[1], pos[2], face, layer),
                        VertexFormat.packUv(atlasU, atlasV),
                        VertexFormat.packColor(cornerInfo.tintFor(face)),
                        VertexFormat.packLight(
                                LightPack.blockOf(packedLight),
                                LightPack.skyOf(packedLight),
                                aoLevel, shade255));
            }

            // Flip the shared diagonal if the other pair is brighter there.
            if (ao[0] + ao[2] < ao[1] + ao[3]) {
                mesh.addIndex(base + 1); mesh.addIndex(base + 2); mesh.addIndex(base + 3);
                mesh.addIndex(base + 1); mesh.addIndex(base + 3); mesh.addIndex(base);
            } else {
                mesh.addIndex(base); mesh.addIndex(base + 1); mesh.addIndex(base + 2);
                mesh.addIndex(base); mesh.addIndex(base + 2); mesh.addIndex(base + 3);
            }
        }

        private int aoLevel(FaceId face, int signA, int signB) {
            if (!options.ambientOcclusion()) return 3;
            // Neighbour-layer cell in front of the corner block's face.
            aoCell[0] = cornerBlock[0] + face.dx;
            aoCell[1] = cornerBlock[1] + face.dy;
            aoCell[2] = cornerBlock[2] + face.dz;
            boolean side1 = opaqueOffset(face.aAxis, signA);
            boolean side2 = opaqueOffset(face.bAxis, signB);
            if (side1 && side2) return 0;
            boolean corner = opaqueOffset2(face.aAxis, signA, face.bAxis, signB);
            int occluders = (side1 ? 1 : 0) + (side2 ? 1 : 0) + (corner ? 1 : 0);
            return 3 - occluders;
        }

        private boolean opaqueOffset(int axis, int delta) {
            aoCell[axis] += delta;
            boolean result = snapshot.opaqueAt(aoCell[0], aoCell[1], aoCell[2]);
            aoCell[axis] -= delta;
            return result;
        }

        private boolean opaqueOffset2(int axisA, int deltaA, int axisB, int deltaB) {
            aoCell[axisA] += deltaA;
            aoCell[axisB] += deltaB;
            boolean result = snapshot.opaqueAt(aoCell[0], aoCell[1], aoCell[2]);
            aoCell[axisA] -= deltaA;
            aoCell[axisB] -= deltaB;
            return result;
        }
    }
}
