package com.ishland.c2me.opts.scheduling.mixin.shutdown;

import com.ishland.c2me.opts.scheduling.common.ITryFlushable;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.world.entity.EntityLike;
import net.minecraft.world.entity.EntityTrackingStatus;
import net.minecraft.world.storage.ChunkDataAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.function.Consumer;

@Mixin(ServerEntityManager.class)
public abstract class MixinServerEntityManager<T extends EntityLike> implements ITryFlushable {

    @Shadow protected abstract LongSet getLoadedChunks();

    @Shadow @Final ChunkDataAccess<T> dataAccess;

    @Shadow protected abstract void loadChunks();

    @Shadow @Final private Long2ObjectMap<EntityTrackingStatus> trackingStatuses;

    @Shadow protected abstract boolean unload(long chunkPos);

    @Shadow protected abstract boolean trySave(long chunkPos, Consumer<T> action);

    @Override
    public LongSet c2me$getChunksToFlush() {
        return this.getLoadedChunks();
    }

    @Override
    public boolean c2me$tryFlush(LongSet pendingChunks) {
        // TODO [VanillaCopy] flush() without the final sync, which is done by the flush() after this
        if (!pendingChunks.isEmpty()) {
            this.dataAccess.awaitAll(false);
            this.loadChunks();
            pendingChunks.removeIf(pos -> {
                final boolean isHidden = this.trackingStatuses.get(pos) == EntityTrackingStatus.HIDDEN;
                return isHidden ? this.unload(pos) : this.trySave(pos, entity -> {
                });
            });
        }

        return pendingChunks.isEmpty();
    }

}
