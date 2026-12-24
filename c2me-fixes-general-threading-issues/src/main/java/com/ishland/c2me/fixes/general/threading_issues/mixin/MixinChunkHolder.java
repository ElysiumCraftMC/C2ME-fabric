package com.ishland.c2me.fixes.general.threading_issues.mixin;

import com.ishland.c2me.base.mixin.access.IThreadedAnvilChunkStorage;
import com.mojang.datafixers.util.Either;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReferenceArray;

@Mixin(ChunkHolder.class)
public abstract class MixinChunkHolder {

    @Shadow
    @Final
    public static CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> UNLOADED_CHUNK_FUTURE;

    @Shadow
    @Final
    public static Either<Chunk, ChunkHolder.Unloaded> UNLOADED_CHUNK;

    @Shadow
    public static ChunkStatus getTargetStatusForLevel(int level) {
        throw new UnsupportedOperationException();
    }

    @Shadow
    private int level;

    @Shadow
    @Final
    ChunkPos pos;

    @Shadow
    protected abstract void combineSavingFuture(CompletableFuture<? extends Either<? extends Chunk, ChunkHolder.Unloaded>> then, String thenDesc);

    @Shadow
    @Final
    private AtomicReferenceArray<CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>>> futuresByStatus;
    @Shadow private CompletableFuture<Chunk> savingFuture;
    @Shadow private volatile CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> tickingFuture;
    @Unique
    private Object schedulingMutex = new Object();

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onInit(CallbackInfo info) {
        this.schedulingMutex = new Object();
    }

    /**
     * getNow throws if the chunk failed to load, which crashes the server when ticking chunks
     */
    @Inject(method = "getWorldChunk", at = @At("HEAD"), cancellable = true)
    private void ignoreFailedChunk(CallbackInfoReturnable<WorldChunk> cir) {
        if (this.tickingFuture.isCompletedExceptionally()) cir.setReturnValue(null);
    }

    /**
     * @author ishland
     * @reason improve handling of async chunk request
     */
    @Overwrite
    public CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> getChunkAt(ChunkStatus targetStatus, ThreadedAnvilChunkStorage chunkStorage) {
        // TODO [VanillaCopy]
        int i = targetStatus.getIndex();
        CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> completableFuture = this.futuresByStatus.get(i);
        if (completableFuture != null) {
            if (completableFuture.isCompletedExceptionally()) return completableFuture; // failed to load, getNow would throw
            Either<Chunk, ChunkHolder.Unloaded> either = completableFuture.getNow(null);
            boolean bl = either != null && either.right().isPresent();
            if (!bl) {
                return completableFuture;
            }
        }

        CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> future;

        synchronized (this.schedulingMutex) {
            // copied from above
            completableFuture = this.futuresByStatus.get(i);
            if (completableFuture != null) {
                if (completableFuture.isCompletedExceptionally()) return completableFuture;
                Either<Chunk, ChunkHolder.Unloaded> either = completableFuture.getNow(null);
                boolean bl = either != null && either.right().isPresent();
                if (!bl) {
                    return completableFuture;
                }
            }
            if (getTargetStatusForLevel(this.level).isAtLeast(targetStatus)) {
                future = new CompletableFuture<>();
                this.futuresByStatus.set(i, future);
                // C2ME - moved down to prevent deadlock
            } else {
                return completableFuture == null ? UNLOADED_CHUNK_FUTURE : completableFuture;
            }
        }

        // ThreadedAnvilChunkStorage#getChunk throws if the previous status failed, which would leave the future above incomplete
        final CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> previousFuture = targetStatus == ChunkStatus.EMPTY ? null : this.getChunkAt(targetStatus.getPrevious(), chunkStorage);
        CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> completableFuture2 = previousFuture != null && previousFuture.isCompletedExceptionally()
                ? previousFuture
                : chunkStorage.getChunk((ChunkHolder) (Object) this, targetStatus);
        this.c2me$combineSavingFuture(completableFuture2, "schedule " + targetStatus); // the redirect below doesn't apply to this mixin
        completableFuture2.whenComplete((either, throwable) -> {
            if (targetStatus == ChunkStatus.LIGHT && (throwable != null || either.right().isPresent())) {
                // lighting only releases the ticket on success, the chunk never unloads and the server never stops otherwise
                ((IThreadedAnvilChunkStorage) chunkStorage).invokeReleaseLightTicket(this.pos);
            }
            if (throwable != null) {
                future.completeExceptionally(throwable);
                return;
            }
            future.complete(either);
        });
        this.futuresByStatus.set(i, completableFuture2);
        return completableFuture2;
    }

    @Dynamic
    @Redirect(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ChunkHolder;combineSavingFuture(Ljava/util/concurrent/CompletableFuture;Ljava/lang/String;)V"))
    private void synchronizeCombineSavingFuture(ChunkHolder holder, CompletableFuture<? extends Either<? extends Chunk, ChunkHolder.Unloaded>> then, String thenDesc) {
        this.c2me$combineSavingFuture(then, thenDesc);
    }

    @Unique
    private void c2me$combineSavingFuture(CompletableFuture<? extends Either<? extends Chunk, ChunkHolder.Unloaded>> then, String thenDesc) {
        // a failure here would prevent the chunk from being saved and unloaded, and the server from stopping
        final CompletableFuture<Either<? extends Chunk, ChunkHolder.Unloaded>> thenRecovered = then.handle((either, throwable) -> throwable != null ? UNLOADED_CHUNK : either);
        synchronized (this) {
            this.combineSavingFuture(thenRecovered, thenDesc);
        }
    }

    /**
     * @author ishland
     * @reason synchronize
     */
    @Overwrite
    public void combineSavingFuture(String string, CompletableFuture<?> completableFuture) {
        synchronized (this) {
            this.savingFuture = this.savingFuture.thenCombine(completableFuture.exceptionally(unused -> null), (chunk, object) -> chunk);
        }
    }

}
