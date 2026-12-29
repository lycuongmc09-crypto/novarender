package com.novarender.client.mixin;

import com.novarender.NovaRenderConfig;
import net.minecraft.client.render.chunk.ChunkBuilder;
import net.minecraft.client.render.chunk.ChunkRendererRegionBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla chunk (re)build entry point.
 *
 * <p>Target (VERIFIED against yarn {@code 1.21.11+build.6}):
 * {@code net.minecraft.client.render.chunk.ChunkBuilder#rebuild(ChunkBuilder$BuiltChunk, ChunkRendererRegionBuilder)V}
 * (intermediary {@code method_3627}). Called on the render thread when a
 * section needs (re)meshing; normally it submits a rebuild task to the
 * builder's scheduler and returns.
 *
 * <p>Feature flag: this mixin only acts when
 * {@link NovaRenderConfig#isEnabled()} is true AND the novarender engine
 * is present ({@link #novarender$tryHandleRebuild(ChunkBuilder, ChunkRendererRegionBuilder)}
 * currently always returns {@code false}, so vanilla always runs). When a
 * future engine implementation returns {@code true} (section handled by
 * novarender), the vanilla rebuild call is cancelled via
 * {@code ci.cancel()} so the section is not meshed twice — and any engine
 * failure falls back to vanilla by leaving {@code handled=false}. Chunk
 * <em>upload</em> is intercepted separately in
 * {@link BuiltChunkUploadMixin} so a section can be
 * meshed by novarender but still uploaded through vanilla.
 *
 * <p>TODO(engine): replace the stub predicate with a call into
 * {@code com.novarender.mesh.SectionMeshBuilder} +
 * {@code com.novarender.engine.ChunkTaskScheduler} over the supplied
 * {@link ChunkRendererRegionBuilder}; return {@code true} only after the section
 * has been accepted for meshing/upload.
 */
@Mixin(ChunkBuilder.class)
public abstract class ChunkBuilderMixin {

    @Inject(method = "rebuild", at = @At("HEAD"), cancellable = true)
    private void novarender$onRebuildHead(ChunkBuilder.BuiltChunk chunk,
                                          ChunkRendererRegionBuilder region,
                                          CallbackInfo ci) {
        if (!NovaRenderConfig.isEnabled()) {
            return; // vanilla rebuild proceeds untouched
        }
        if (novarender$tryHandleRebuild(chunk, region)) {
            ci.cancel(); // novarender owns this section; skip vanilla meshing
        }
        // else: vanilla rebuild proceeds (fallback path)
    }

    /**
     * Engine seam. Returns {@code true} iff novarender has taken ownership
     * of meshing {@code chunk} from {@code region} (queued or finished).
     * The stub keeps vanilla in charge of every section until the mesh
     * engine is wired in — this is intentional and safe.
     */
    private boolean novarender$tryHandleRebuild(ChunkBuilder.BuiltChunk chunk,
                                                  ChunkRendererRegionBuilder region) {
        // TODO(engine): SectionSnapshot.from(region) -> scheduler.submit(...)
        // Log at debug level would require a verbosity flag; keep silent here
        // because this fires once per dirty section per frame.
        return false;
    }
}
