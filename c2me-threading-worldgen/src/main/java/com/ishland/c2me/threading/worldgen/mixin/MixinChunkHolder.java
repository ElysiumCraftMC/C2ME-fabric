package com.ishland.c2me.threading.worldgen.mixin;

import com.ishland.c2me.base.mixin.access.IThreadedAnvilChunkStorage;
import com.ishland.c2me.threading.worldgen.common.Config;
import com.mojang.datafixers.util.Either;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.util.thread.ThreadExecutor;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

@Mixin(value = ChunkHolder.class, priority = 1110) // targets a method overwritten by c2me-fixes-general-threading-issues
public abstract class MixinChunkHolder {

    @Shadow
    public abstract CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> getChunkAt(ChunkStatus targetStatus, ThreadedAnvilChunkStorage chunkStorage);

    /**
     * ThreadedAnvilChunkStorage#getChunk takes the much cheaper loading path only if the previous status is already completed
     */
    @Redirect(method = "getChunkAt", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ThreadedAnvilChunkStorage;getChunk(Lnet/minecraft/server/world/ChunkHolder;Lnet/minecraft/world/chunk/ChunkStatus;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> waitForPreviousStatus(ThreadedAnvilChunkStorage instance, ChunkHolder holder, ChunkStatus requiredStatus) {
        if (requiredStatus == ChunkStatus.EMPTY) return c2me$getChunk(instance, holder, requiredStatus);
        return this.getChunkAt(requiredStatus.getPrevious(), instance)
                .thenComposeAsync(
                        unused -> c2me$getChunk(instance, holder, requiredStatus),
                        r -> {
                            final ThreadExecutor<Runnable> executor = ((IThreadedAnvilChunkStorage) instance).getMainThreadExecutor();
                            if (Config.asyncScheduling || executor.isOnThread()) {
                                r.run();
                            } else {
                                executor.execute(r);
                            }
                        }
                );
    }

    /**
     * Done here as other modules already modify the return value of ThreadedAnvilChunkStorage#getChunk,
     * and only one cancellable injector is executed
     */
    @Unique
    private static CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> c2me$getChunk(ThreadedAnvilChunkStorage tacs, ChunkHolder holder, ChunkStatus requiredStatus) {
        return tacs.getChunk(holder, requiredStatus).thenCompose(either -> {
            if (either.left().isPresent()) return CompletableFuture.completedFuture(either);
            return CompletableFuture.supplyAsync(() -> {
                if (ChunkHolder.getTargetStatusForLevel(holder.getLevel()).isAtLeast(requiredStatus)) {
                    return c2me$getChunk(tacs, holder, requiredStatus); // the chunk is needed again after it was cancelled
                } else {
                    return CompletableFuture.completedFuture(either);
                }
            }, ((IThreadedAnvilChunkStorage) tacs).getMainThreadExecutor()).thenCompose(Function.identity());
        });
    }

}
