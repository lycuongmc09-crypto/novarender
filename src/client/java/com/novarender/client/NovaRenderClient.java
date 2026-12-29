package com.novarender.client;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * NovaRender client entrypoint (client-only mod).
 *
 * <p>Scaffold stub only: logs initialisation. The render pipeline plugs in here.
 */
public final class NovaRenderClient implements ClientModInitializer {

    public static final String MOD_ID = "novarender";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        LOGGER.info("[novarender] client initialising (scaffold stub)");

        // TODO(render): construct the chunk task scheduler
        //   (com.novarender.engine.ChunkTaskScheduler) and register its lifecycle hooks.
        // TODO(render): construct meshing
        //   (com.novarender.mesh.SectionMeshBuilder / SectionSnapshot pipeline)
        //   fed by a SectionSampler over the live client world.
        // TODO(render): construct the GL side
        //   (com.novarender.render.gl.Gl33RenderDevice / RegionBuffer)
        //   and hand built LayerMesh batches to it.
        // TODO(render): enable culling
        //   (com.novarender.render.cull.CullDecider / SectionVisibility)
        //   and hook the chunk-render mixins in novarender.client.mixins.json.
        // TODO(render): register a shutdown hook to release region buffers / GL objects.
    }
}
