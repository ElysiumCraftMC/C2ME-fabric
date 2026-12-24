package com.ishland.c2me.opts.scheduling.mixin.shutdown;

import com.ishland.c2me.opts.scheduling.common.ITryFlushable;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ProgressListener;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.locks.LockSupport;

@Mixin(ServerWorld.class)
public class MixinServerWorld {

    @Shadow @Final private ServerChunkManager chunkManager;

    @Shadow @Final private ServerEntityManager<Entity> entityManager;

    /**
     * {@link com.ishland.c2me.opts.scheduling.mixin.task_scheduling.MixinEntityChunkDataAccess} makes entity chunks
     * finish loading on the chunk manager, so vanilla flush() waits forever for them if they are not executed here
     */
    @Inject(method = "save", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ServerEntityManager;flush()V"))
    private void flushPendingEntityChunks(ProgressListener progressListener, boolean flush, boolean savingDisabled, CallbackInfo ci) {
        final ITryFlushable flushable = (ITryFlushable) this.entityManager;
        final LongSet pendingChunks = flushable.c2me$getChunksToFlush();
        while (!flushable.c2me$tryFlush(pendingChunks)) {
            while (this.chunkManager.executeQueuedTasks()) ;
            LockSupport.parkNanos("waiting for completion", 1_000_000);
        }
    }

}
