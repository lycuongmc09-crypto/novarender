package com.novarender.client.mixin;

import com.novarender.NovaRenderConfig;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.chunk.ChunkBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Entry hook into the vanilla render loop.
 *
 * <p>Target (VERIFIED against yarn {@code 1.21.11+build.6}):
 * {@code net.minecraft.client.render.WorldRenderer#updateChunks(Camera)V}
 * (intermediary {@code method_3269}). This is the per-frame update that
 * drives vanilla chunk rebuild scheduling (called from
 * {@code WorldRenderer#render*} via the frame loop).
 *
 * <p>Behaviour: while {@link NovaRenderConfig} is disabled this is a pure
 * observer — vanilla still schedules/rebuilds/uploads exactly as normal.
 * The hook deliberately does NOT cancel; replacement of the scheduling
 * decision lives in {@link ChunkBuilderMixin} /
 * {@link BuiltChunkMixin}, which only cancel once the novarender engine
 * reports the section handled. Keeping this hook non-cancelling is what
 * guarantees "mod disabled or engine broken => vanilla renders".
 *
 * <p>TODO(engine): forward camera + world to the async scheduler
 * ({@code com.novarender.engine.ChunkTaskScheduler}) and culling
 * ({@code com.novarender.render.cull.CullDecider}) here.
 */
@Mixin(WorldRenderer.class)
public abstract class WorldRendererMixin {

    @Inject(method = "updateChunks", at = @At("HEAD"))
    private void novarender$onUpdateChunksHead(Camera camera, CallbackInfo ci) {
        if (!NovaRenderConfig.isEnabled()) {
            return;
        }
        // Observation point only (no ci.cancel): vanilla proceeds.
        // Engine integration TODO: enqueue visible-section work here.
    }

    /**
     * Defensive accessor for the vanilla {@link ChunkBuilder} owned by the
     * renderer. Target VERIFIED: {@code WorldRenderer#getChunkBuilder()}
     * ({@code method_34810}, yarn 1.21.11+build.6), field
     * {@code chunkBuilder} ({@code field_45614}).
     *
     * <p>Currently unused by the flagged path (kept so the engine can reach
     * the builder without a second mixin field accessor). Still compiled
     * against the verified signature.
     */
    @Inject(method = "getChunkBuilder", at = @At("HEAD"), cancellable = true)
    private void novarender$getChunkBuilderObserved(CallbackInfoReturnable<ChunkBuilder> cir) {
        if (!NovaRenderConfig.isEnabled()) {
            return; // vanilla return value stands
        }
        // No-op observation; wiring the engine builder in is a follow-up
        // that must preserve the vanilla fallback (see VERIFY.md).
    }
}
