package com.novarender.client.mixin;

import com.novarender.NovaRenderConfig;
import net.minecraft.client.render.chunk.ChunkBuilder;
import net.minecraft.client.render.chunk.ChunkRendererRegionBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Per-section rebuild-scheduling hook.
 *
 * <p>Target (VERIFIED against yarn {@code 1.21.11+build.6}):
 * {@code ChunkBuilder$BuiltChunk#scheduleRebuild(ChunkRendererRegionBuilder)V}
 * — intermediary {@code method_22777}. This overload (taking a
 * {@link ChunkRendererRegionBuilder}) is distinct from
 * {@code scheduleRebuild(boolean)} ({@code method_3654}) and from
 * {@code rebuild(ChunkRendererRegionBuilder)} ({@code method_22781}); the
 * descriptor in the {@code @Inject} below disambiguates them.
 *
 * <p>The hook is an observer only: it never cancels, so vanilla section
 * scheduling is unchanged whether the flag is on or off. When the engine
 * lands, this is where "cancel vanilla schedule + submit to
 * ChunkTaskScheduler instead" will be implemented, gated on
 * {@link NovaRenderConfig#isEnabled()} and on the scheduler accepting the
 * section. Layer upload is intercepted in
 * {@link ChunkBuilderUploadMixin}.
 */
@Mixin(ChunkBuilder.BuiltChunk.class)
public abstract class BuiltChunkMixin {

    @Inject(method = "scheduleRebuild(Lnet/minecraft/client/render/chunk/ChunkRendererRegionBuilder;)V",
            at = @At("HEAD"))
    private void novarender$onScheduleRebuild(ChunkRendererRegionBuilder region, CallbackInfo ci) {
        if (!NovaRenderConfig.isEnabled()) {
            return;
        }
        // TODO(engine): offer (this section, region) to ChunkTaskScheduler.
    }
}
