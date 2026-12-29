package com.novarender.client.mixin;

import com.novarender.NovaRenderConfig;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.render.chunk.ChunkBuilder;
import net.minecraft.client.render.chunk.ChunkRenderData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Per-layer GL upload hook (see {@link ChunkBuilderUploadMixin} for the
 * queue-drain hook; a mixin class targets exactly one class, hence the
 * split).
 *
 * <p>Target (VERIFIED against yarn {@code 1.21.11+build.6}):
 * {@code ChunkBuilder$BuiltChunk#uploadLayer(Map, ChunkRenderData)CompletableFuture}
 * — intermediary {@code method_72050},
 * {@code (Ljava/util/Map;Lhtl;)Ljava/util/concurrent/CompletableFuture;}
 * where {@code Lhtl = net.minecraft.class_11516 = ChunkRenderData}.
 * Confirmed against the yarn tiny file directly (1.21.11+build.6), not
 * from memory of older versions.
 *
 * <p>Observer only today (no cancel): vanilla uploads every layer.
 * Engine rule for later: cancel only engine-owned sections and return a
 * completed future (see {@link ChunkBuilderUploadMixin}).
 */
@Mixin(ChunkBuilder.BuiltChunk.class)
public abstract class BuiltChunkUploadMixin {

    @Inject(method = "uploadLayer(Ljava/util/Map;Lnet/minecraft/client/render/chunk/ChunkRenderData;)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"), cancellable = true)
    private void novarender$onUploadLayer(Map<?, ?> layers,
                                          ChunkRenderData data,
                                          CallbackInfoReturnable<CompletableFuture<?>> cir) {
        if (!NovaRenderConfig.isEnabled()) {
            return;
        }
        // TODO(engine): if this section is engine-owned and already uploaded
        // to novarender region buffers: cir.setReturnValue(completedFuture);
        // and return. Otherwise vanilla upload proceeds.
    }
}
