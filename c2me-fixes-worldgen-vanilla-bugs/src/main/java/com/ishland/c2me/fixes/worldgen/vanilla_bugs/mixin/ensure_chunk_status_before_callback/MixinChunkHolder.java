package com.ishland.c2me.fixes.worldgen.vanilla_bugs.mixin.ensure_chunk_status_before_callback;

import com.ishland.c2me.base.mixin.access.IThreadedAnvilChunkStorage;
import com.mojang.datafixers.util.Either;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.CompletableFuture;

@Mixin(ChunkHolder.class)
public abstract class MixinChunkHolder {

    @Shadow public abstract CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> getTickingFuture();

    @Shadow public abstract CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> getAccessibleFuture();

    @Shadow public abstract CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> getEntityTickingFuture();

    /**
     * The callback is scheduled, so the chunk may have been downgraded in the meantime.
     * Delivering it anyway leaves entity chunks loaded without a corresponding chunk.
     */
    @Dynamic
    @Redirect(method = "method_31412", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ThreadedAnvilChunkStorage;onChunkStatusChange(Lnet/minecraft/util/math/ChunkPos;Lnet/minecraft/server/world/ChunkHolder$LevelType;)V"))
    private void ensureChunkStatusBeforeCallback(ThreadedAnvilChunkStorage instance, ChunkPos chunkPos, ChunkHolder.LevelType levelType) {
        final boolean isReached = switch (levelType) {
            case INACCESSIBLE -> true;
            case BORDER -> c2me$isStatusReached(this.getAccessibleFuture());
            case TICKING -> c2me$isStatusReached(this.getTickingFuture());
            case ENTITY_TICKING -> c2me$isStatusReached(this.getEntityTickingFuture());
        };
        if (isReached) ((IThreadedAnvilChunkStorage) instance).invokeOnChunkStatusChange(chunkPos, levelType);
    }

    @Unique
    private static boolean c2me$isStatusReached(CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> future) {
        return future.isDone() && !future.isCompletedExceptionally() && future.join().left().isPresent();
    }

}
