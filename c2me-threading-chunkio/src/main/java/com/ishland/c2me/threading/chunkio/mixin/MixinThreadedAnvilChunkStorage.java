package com.ishland.c2me.threading.chunkio.mixin;

import com.ibm.asyncutil.locks.AsyncNamedLock;
import com.ishland.c2me.base.common.GlobalExecutors;
import com.ishland.c2me.base.common.theinterface.IPendingWriteCounter;
import com.ishland.c2me.base.common.util.SneakyThrow;
import com.ishland.c2me.base.mixin.access.IChunkHolder;
import com.ishland.c2me.threading.chunkio.common.AsyncSerializationManager;
import com.ishland.c2me.threading.chunkio.common.BlendingInfoUtil;
import com.ishland.c2me.threading.chunkio.common.ChunkIoMainThreadTaskUtils;
import com.ishland.c2me.threading.chunkio.common.Config;
import com.ishland.c2me.threading.chunkio.common.IAsyncChunkStorage;
import com.ishland.c2me.threading.chunkio.common.ISerializingRegionBasedStorage;
import com.ishland.c2me.threading.chunkio.common.ProtoChunkExtension;
import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.util.Either;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteMaps;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.Util;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.thread.ThreadExecutor;
import net.minecraft.world.ChunkSerializer;
import net.minecraft.world.PersistentStateManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.ProtoChunk;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.poi.PointOfInterestStorage;
import net.minecraft.world.storage.StorageIoWorker;
import net.minecraft.world.storage.VersionedChunkStorage;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

@Mixin(ThreadedAnvilChunkStorage.class)
public abstract class MixinThreadedAnvilChunkStorage extends VersionedChunkStorage implements ChunkHolder.PlayersWatchingChunkProvider {

    public MixinThreadedAnvilChunkStorage(Path path, DataFixer dataFixer, boolean bl) {
        super(path, dataFixer, bl);
    }

    @Shadow
    @Final
    private ServerWorld world;

    @Shadow
    @Final
    private PointOfInterestStorage pointOfInterestStorage;

    @Shadow
    protected abstract byte mark(ChunkPos chunkPos, ChunkStatus.ChunkType chunkType);

    @Shadow
    @Final
    private static Logger LOGGER;

    @Shadow
    protected abstract void markAsProtoChunk(ChunkPos chunkPos);

    @Shadow
    @Final
    private Supplier<PersistentStateManager> persistentStateManagerFactory;

    @Shadow
    @Final
    private ThreadExecutor<Runnable> mainThreadExecutor;

    @Shadow
    protected abstract boolean isLevelChunk(ChunkPos chunkPos);

    @Shadow
    private ChunkGenerator chunkGenerator;

    @Shadow
    protected abstract boolean save(Chunk chunk);

    @Shadow
    protected abstract void save(boolean flush);

    @Shadow
    protected abstract NbtCompound updateChunkNbt(NbtCompound nbt);

    @Shadow
    private static boolean containsStatus(NbtCompound nbtCompound) {
        throw new AbstractMethodError();
    }

    @Shadow protected abstract Chunk getProtoChunk(ChunkPos chunkPos);

    @Mutable
    @Shadow @Final private Long2ByteMap chunkToType;
    private AsyncNamedLock<ChunkPos> chunkLock = AsyncNamedLock.createFair();

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onInit(CallbackInfo info) {
        chunkLock = AsyncNamedLock.createFair();
        this.chunkToType = Long2ByteMaps.synchronize(this.chunkToType);
    }

    private Set<ChunkPos> scheduledChunks = new HashSet<>();

    /**
     * @author ishland
     * @reason async io and deserialization
     */
    @Overwrite
    private CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> loadChunk(ChunkPos pos) {
        if (scheduledChunks == null) scheduledChunks = new HashSet<>();
        synchronized (scheduledChunks) {
            if (scheduledChunks.contains(pos)) throw new IllegalArgumentException("Already scheduled");
            scheduledChunks.add(pos);
        }

        final CompletableFuture<Optional<NbtCompound>> poiData = ((IAsyncChunkStorage) ((com.ishland.c2me.base.mixin.access.ISerializingRegionBasedStorage) this.pointOfInterestStorage).getWorker()).getNbtAtAsync(pos)
                .exceptionally(throwable -> {
                    if (!Config.recoverFromErrors) SneakyThrow.sneaky(throwable);
                    LOGGER.error("Couldn't load poi data for chunk {}, poi data will be lost!", pos, throwable);
                    return Optional.empty();
                });

        final ReferenceArrayList<Runnable> mainThreadQueue = new ReferenceArrayList<>();

        return getUpdatedChunkNbtAtAsync(pos)
                .thenApply(optional -> optional.filter(nbtCompound -> {
                    boolean bl = containsStatus(nbtCompound);
                    if (!bl) {
                        LOGGER.error("Chunk file at {} is missing level data, skipping", pos);
                    }

                    return bl;
                }))
                .thenApplyAsync(optional -> {
                    if (optional.isPresent()) {
                        ChunkIoMainThreadTaskUtils.push(mainThreadQueue);
                        try {
                            return ChunkSerializer.deserialize(this.world, this.pointOfInterestStorage, pos, optional.get());
                        } finally {
                            ChunkIoMainThreadTaskUtils.pop(mainThreadQueue);
                        }
                    }

                    return null;
                }, GlobalExecutors.executor)
                .exceptionally(throwable -> {
                    if (!Config.recoverFromErrors) SneakyThrow.sneaky(throwable);
                    LOGGER.error("Couldn't load chunk {}, chunk data will be lost!", pos, throwable);
                    mainThreadQueue.clear();
                    return null;
                })
                .thenCompose(protoChunk -> {
                    ProtoChunk res = protoChunk != null ? protoChunk : (ProtoChunk) this.getProtoChunk(pos);
                    if (res.getBelowZeroRetrogen() != null || res.getStatus().getChunkType() == ChunkStatus.ChunkType.PROTOCHUNK) {
                        final CompletionStage<List<BitSet>> blendingInfos = BlendingInfoUtil.getBlendingInfos((StorageIoWorker) this.getWorker(), pos);
                        return blendingInfos.thenApply(bitSet -> {
                            ((ProtoChunkExtension) res).setBlendingInfo(pos, bitSet);
                            return res;
                        });
                    } else {
                        return CompletableFuture.completedFuture(res);
                    }
                })
                .thenApplyAsync(protoChunk -> {
                    final CompletableFuture<Void> mainThreadLoadFuture = poiData.thenAcceptAsync(poiNbt -> {
                        try {
                            ((ISerializingRegionBasedStorage) this.pointOfInterestStorage).update(pos, poiNbt.orElse(null));
                        } catch (Throwable t) {
                            if (!Config.recoverFromErrors) SneakyThrow.sneaky(t);
                            LOGGER.error("Couldn't load poi data for chunk {}, poi data will be lost!", pos, t);
                        }
                        ChunkIoMainThreadTaskUtils.drainQueue(mainThreadQueue);
                    }, this.mainThreadExecutor);
                    mainThreadLoadFuture.exceptionally(throwable -> {
                        LOGGER.error("Couldn't load poi data for chunk {}", pos, throwable);
                        return null;
                    });
                    ((ProtoChunkExtension) protoChunk).c2me$setMainThreadLoadFuture(mainThreadLoadFuture);
                    this.mark(pos, protoChunk.getStatus().getChunkType());
                    return Either.<Chunk, ChunkHolder.Unloaded>left(protoChunk);
                }, GlobalExecutors.invokingExecutor)
                .whenComplete((either, throwable) -> {
                    if (throwable != null) LOGGER.error("Couldn't load chunk {}", pos, throwable);
                    // must happen before the returned future is completed, as the chunk can be loaded again right after that
                    synchronized (scheduledChunks) {
                        scheduledChunks.remove(pos);
                    }
                });

        // [VanillaCopy] - for reference
        /*
        return CompletableFuture.supplyAsync(() -> {
         try {
            this.world.getProfiler().visit("chunkLoad");
            CompoundTag compoundTag = this.getUpdatedChunkNbt(pos);
            if (compoundTag != null) {
               boolean bl = compoundTag.contains("Level", 10) && compoundTag.getCompound("Level").contains("Status", 8);
               if (bl) {
                  Chunk chunk = ChunkSerializer.deserialize(this.world, this.structureManager, this.pointOfInterestStorage, pos, compoundTag);
                  this.method_27053(pos, chunk.getStatus().getChunkType());
                  return Either.left(chunk);
               }

               LOGGER.error((String)"Chunk file at {} is missing level data, skipping", (Object)pos);
            }
         } catch (CrashException var5) {
            Throwable throwable = var5.getCause();
            if (!(throwable instanceof IOException)) {
               this.method_27054(pos);
               throw var5;
            }

            LOGGER.error((String)"Couldn't load chunk {}", (Object)pos, (Object)throwable);
         } catch (Exception var6) {
            LOGGER.error((String)"Couldn't load chunk {}", (Object)pos, (Object)var6);
         }

         this.method_27054(pos);
         return Either.left(new ProtoChunk(pos, UpgradeData.NO_UPGRADE_DATA, this.world));
      }, this.mainThreadExecutor);
         */
    }

    @Inject(method = "getChunk", at = @At("RETURN"), cancellable = true)
    private void waitForMainThreadLoad(ChunkHolder holder, ChunkStatus requiredStatus, CallbackInfoReturnable<CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>>> cir) {
        if (requiredStatus == ChunkStatus.EMPTY) {
            // the chunk must not be unloaded and loaded again in the meantime
            ((IChunkHolder) holder).invokeCombineSavingFuture("main thread load", cir.getReturnValue().thenCompose(either -> either.map(
                    chunk -> ((ProtoChunkExtension) chunk).c2me$getMainThreadLoadFuture(),
                    unloaded -> CompletableFuture.completedFuture(null)
            )));
        } else if (requiredStatus == ChunkStatus.FULL.getPrevious()) {
            cir.setReturnValue(cir.getReturnValue().thenCompose(either -> {
                if (either.left().orElse(null) instanceof ProtoChunk protoChunk) {
                    return ((ProtoChunkExtension) protoChunk).c2me$getMainThreadLoadFuture().thenApply(unused -> either);
                }
                return CompletableFuture.completedFuture(either);
            }));
        }
    }

    /**
     * @author ishland
     * @reason skip datafixer if possible, which also avoids modifying data that is being written to disk
     */
    @Overwrite
    public CompletableFuture<Optional<NbtCompound>> getUpdatedChunkNbt(ChunkPos chunkPos) {
        // TODO [VanillaCopy]
        return this.getNbt(chunkPos).thenCompose(nbt -> {
            if (nbt.isEmpty() || VersionedChunkStorage.getDataVersion(nbt.get()) == SharedConstants.getGameVersion().getWorldVersion()) {
                return CompletableFuture.completedFuture(nbt);
            }
            return CompletableFuture.supplyAsync(() -> nbt.map(this::updateChunkNbt), Util.getMainWorkerExecutor());
        });
    }

    private CompletableFuture<Optional<NbtCompound>> getUpdatedChunkNbtAtAsync(ChunkPos pos) {
        // the chunk may still be saving after it was unloaded, reading before that finishes yields outdated data
        return chunkLock.acquireLock(pos).toCompletableFuture().thenCompose(lockToken -> {
            lockToken.releaseLock();
            return getUpdatedChunkNbt(pos);
        });
    }

    private ConcurrentLinkedQueue<CompletableFuture<Void>> saveFutures = new ConcurrentLinkedQueue<>();

    /**
     * Chunks being saved take several times more memory than loaded chunks
     */
    @Unique
    private static final int c2me$MAX_PENDING_SAVES = GlobalExecutors.GLOBAL_EXECUTOR_PARALLELISM * 64;

    @Unique
    private static final long c2me$MAX_SAVE_DELAY_NANOS = TimeUnit.SECONDS.toNanos(2);

    @Unique
    private final AtomicInteger c2me$pendingSerializations = new AtomicInteger();

    @Unique
    private boolean c2me$isFlushing = false;

    @Unique
    private boolean c2me$hasTooManyPendingSaves() {
        int count = this.c2me$pendingSerializations.get();
        if (this.getWorker() instanceof IPendingWriteCounter counter) count += counter.c2me$getPendingWriteCount();
        return count >= c2me$MAX_PENDING_SAVES;
    }

    @Inject(method = "save(Z)V", at = @At("HEAD"))
    private void beforeSaveAll(boolean flush, CallbackInfo ci) {
        this.c2me$isFlushing = flush;
    }

    @Inject(method = "save(Z)V", at = @At("RETURN"))
    private void afterSaveAll(boolean flush, CallbackInfo ci) {
        this.c2me$isFlushing = false;
    }

    @Inject(method = "save(Lnet/minecraft/world/chunk/Chunk;)Z", at = @At("HEAD"))
    private void beforeSaveChunk(Chunk chunk, CallbackInfoReturnable<Boolean> cir) {
        if (this.c2me$isFlushing) this.mainThreadExecutor.runTasks(() -> !c2me$hasTooManyPendingSaves());
    }

    @Redirect(method = "unloadChunks", at = @At(value = "INVOKE", target = "Ljava/util/Queue;poll()Ljava/lang/Object;"))
    private Object limitUnloadedChunks(Queue<?> unloadTaskQueue) {
        if (c2me$hasTooManyPendingSaves()) {
            if (!this.c2me$isFlushing) return null; // continue in the next tick
            this.mainThreadExecutor.runTasks(() -> !c2me$hasTooManyPendingSaves());
        }
        return unloadTaskQueue.poll();
    }

    @Dynamic
    @Redirect(method = "method_18843", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ThreadedAnvilChunkStorage;save(Lnet/minecraft/world/chunk/Chunk;)Z"))
    // method: consumer in tryUnloadChunk
    private boolean asyncSave(ThreadedAnvilChunkStorage tacs, Chunk chunk, ChunkHolder holder) {
        return c2me$asyncSave(chunk, holder);
    }

    @Unique
    private boolean c2me$asyncSave(Chunk chunk, ChunkHolder holder) {
        // TODO [VanillaCopy] - check when updating minecraft version
        this.pointOfInterestStorage.saveChunk(chunk.getPos());
        if (!chunk.needsSaving()) {
            return false;
        } else {
            chunk.setNeedsSaving(false);
            ChunkPos chunkPos = chunk.getPos();

            try {
                ChunkStatus chunkStatus = chunk.getStatus();
                if (chunkStatus.getChunkType() != ChunkStatus.ChunkType.LEVELCHUNK) {
                    if (this.isLevelChunk(chunkPos)) {
                        return false;
                    }

                    if (chunkStatus == ChunkStatus.EMPTY && chunk.getStructureStarts().values().stream().noneMatch(StructureStart::hasChildren)) {
                        return false;
                    }
                }

                this.world.getProfiler().visit("chunkSave");
                // C2ME start - async serialization
                // block entities and light data are gone after this method returns, so every attempt has to use this scope
                AsyncSerializationManager.Scope scope = new AsyncSerializationManager.Scope(chunk, world, null);
                if (saveFutures == null) saveFutures = new ConcurrentLinkedQueue<>();
                this.c2me$pendingSerializations.incrementAndGet();

                // the lock is held until the final data is submitted, so that the chunk can't be loaded with outdated data
                saveFutures.add(chunkLock.acquireLock(chunkPos).toCompletableFuture().thenCompose(lockToken ->
                        c2me$serializeWhenIdle(chunk, holder, scope, System.nanoTime() + c2me$MAX_SAVE_DELAY_NANOS)
                                .thenAccept(nbt -> this.setNbt(chunkPos, nbt))
                                .handle((unused, throwable) -> {
                                    this.c2me$pendingSerializations.decrementAndGet();
                                    lockToken.releaseLock();
                                    if (throwable != null) LOGGER.error("Failed to save chunk {},{}", chunkPos.x, chunkPos.z, throwable);
                                    return null;
                                })));
                this.mark(chunkPos, chunkStatus.getChunkType());
                // C2ME end
                return true;
            } catch (Exception var5) {
                LOGGER.error((String) "Failed to save chunk {},{}", (Object) chunkPos.x, chunkPos.z, var5);
                return false;
            }
        }
    }

    /**
     * Worldgen of neighbor chunks may still write to ProtoChunks, which is tracked by the saving future.
     * This only waits for a limited time as these neighbors may in turn wait for this chunk to be loaded again.
     */
    @Unique
    private CompletableFuture<NbtCompound> c2me$serializeWhenIdle(Chunk chunk, ChunkHolder holder, AsyncSerializationManager.Scope scope, long deadline) {
        final CompletableFuture<Chunk> savingFuture = holder.getSavingFuture();
        final long remainingNanos = deadline - System.nanoTime();
        // WorldChunks don't change after unloading
        final boolean canWait = !(chunk instanceof WorldChunk) && remainingNanos > 0;
        if (canWait && !savingFuture.isDone()) {
            return savingFuture.handle((unused, throwable) -> null)
                    .completeOnTimeout(null, remainingNanos, TimeUnit.NANOSECONDS)
                    .thenComposeAsync(unused -> c2me$retrySerialize(chunk, holder, scope, deadline), this.mainThreadExecutor);
        }
        return CompletableFuture.supplyAsync(() -> {
                    if (canWait && holder.getSavingFuture() != savingFuture) return Optional.<NbtCompound>empty(); // retry
                    return Optional.of(c2me$serialize(chunk, scope));
                }, GlobalExecutors.executor)
                .exceptionallyAsync(throwable -> {
                    LOGGER.error("Failed to serialize chunk {},{} asynchronously, falling back to sync serialization", chunk.getPos().x, chunk.getPos().z, throwable);
                    return Optional.of(c2me$serialize(chunk, scope));
                }, this.mainThreadExecutor)
                .thenCompose(nbt -> nbt.map(CompletableFuture::completedFuture)
                        .orElseGet(() -> CompletableFuture.supplyAsync(() -> c2me$retrySerialize(chunk, holder, scope, deadline), this.mainThreadExecutor).thenCompose(Function.identity())));
    }

    @Unique
    private CompletableFuture<NbtCompound> c2me$retrySerialize(Chunk chunk, ChunkHolder holder, AsyncSerializationManager.Scope previous, long deadline) {
        chunk.setNeedsSaving(false);
        return c2me$serializeWhenIdle(chunk, holder, new AsyncSerializationManager.Scope(chunk, this.world, previous), deadline);
    }

    @Unique
    private NbtCompound c2me$serialize(Chunk chunk, AsyncSerializationManager.Scope scope) {
        AsyncSerializationManager.push(scope);
        try {
            return ChunkSerializer.serialize(this.world, chunk);
        } finally {
            AsyncSerializationManager.pop(scope);
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void onTick(CallbackInfo info) {
        this.c2me$isFlushing = false; // still set if save(true) threw an exception
        GlobalExecutors.executor.execute(() -> saveFutures.removeIf(CompletableFuture::isDone));
    }

    @Override
    public void completeAll() {
        // wait for serialization to complete, which may add further futures
        this.mainThreadExecutor.runTasks(() -> {
            CompletableFuture<Void> future;
            while ((future = saveFutures.peek()) != null && future.isDone()) saveFutures.remove(future);
            return future == null;
        });
        super.completeAll();
    }
}
