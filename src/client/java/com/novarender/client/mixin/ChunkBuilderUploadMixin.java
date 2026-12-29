package com.novarender.client.mixin;

import com.novarender.NovaRenderConfig;
import net.minecraft.client.render.chunk.ChunkBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Render-thread upload path: per-layer GL upload + queue drain.
 *
 * <p>Targets (VERIFIED against yarn {@code 1.21.11+build.6}):
 * <ul>
 *   <li>{@code ChunkBuilder$BuiltChunk#uploadLayer(Map, ChunkRenderData)CompletableFuture}
 *       — intermediary {@code method_72050}
 *       ({@code (Ljava/util/Map;Lhtl;)Ljava/util/concurrent/CompletableFuture;},
 *       {@code Lhtl = ChunkRenderData}). Render-thread upload of one
 *       layer's buffers; the last point before vanilla owns the GL
 *       objects.</li>
 *   <li>{@code ChunkBuilder#upload()V} — intermediary {@code method_22761}:
 *       drains the builder's upload queue on the render thread (called
 *       from the frame loop).</li>
 * </ul>
 *
 * <p>One mixin class cannot target two different classes, so
 * {@code uploadLayer} (on {@code BuiltChunk}) is hooked from the sibling
 * {@link BuiltChunkUploadMixin}; this class observes the queue-drain
 * hook only and never cancels.
 *
 * <p>Future engine rule (documented, not yet implemented): cancel
 * {@code uploadLayer} only for sections novarender itself uploaded into
 * its region buffers, and return an already-completed future so vanilla
 * callers awaiting upload never hang. Everything else stays vanilla.
 */
@Mixin(ChunkBuilder.class)
public abstract class ChunkBuilderUploadMixin {

    @Inject(method = "upload", at = @At("HEAD"))
    private void novarender$onUploadHead(CallbackInfo ci) {
        if (!NovaRenderConfig.isEnabled()) {
            return; // vanilla drain proceeds untouched
        }
        // TODO(engine): drain novarender upload results here, before/after
        // vanilla upload() depending on which sections the engine owns.
    }
}
