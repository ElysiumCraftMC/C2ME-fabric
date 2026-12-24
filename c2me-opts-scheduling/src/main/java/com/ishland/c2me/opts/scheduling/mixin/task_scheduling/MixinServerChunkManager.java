package com.ishland.c2me.opts.scheduling.mixin.task_scheduling;

import com.ishland.c2me.base.mixin.access.IServerChunkManager;
import com.ishland.c2me.opts.scheduling.common.DuckChunkHolder;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.LightType;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.util.concurrent.Executor;

@Mixin(ServerChunkManager.class)
public abstract class MixinServerChunkManager {

    @Shadow @Nullable protected abstract ChunkHolder getChunkHolder(long pos);

    /**
     * @author ishland
     * @reason submit a single task for all updates of a chunk
     */
    @Overwrite
    public void onLightUpdate(LightType type, ChunkSectionPos pos) {
        final DuckChunkHolder holder = (DuckChunkHolder) this.getChunkHolder(ChunkPos.toLong(pos.getSectionX(), pos.getSectionZ())); // thread-safe
        if (holder == null) return;
        holder.c2me$queueLightSectionDirty(type, pos.getSectionY());
        if (holder.c2me$shouldScheduleUndirty()) {
            final Executor executor = ((IServerChunkManager) this).getMainThreadExecutor();
            executor.execute(holder::c2me$undirtyLight);
        }
    }

}
