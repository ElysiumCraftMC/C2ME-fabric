package com.ishland.c2me.opts.scheduling.mixin.idle_tasks.autosave.enhanced_autosave;

import com.ishland.c2me.opts.scheduling.common.idle_tasks.IThreadedAnvilChunkStorage;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectBidirectionalIterator;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.util.thread.ThreadExecutor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ConcurrentModificationException;

@Mixin(ThreadedAnvilChunkStorage.class)
public abstract class MixinThreadedAnvilChunkStorage implements IThreadedAnvilChunkStorage {

    @Unique
    private static final int c2me$MAX_SEARCH_PER_CALL = 128;

    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> currentChunkHolders;

    @Shadow protected abstract boolean save(ChunkHolder chunkHolder);

    @Shadow private volatile Long2ObjectLinkedOpenHashMap<ChunkHolder> chunkHolders;

    @Shadow @Final private ThreadExecutor<Runnable> mainThreadExecutor;

    @Shadow @Final private ServerWorld world;

    /**
     * The map returned by chunkHolders is never modified, so its iterator can be kept across ticks
     */
    @Unique
    private Long2ObjectLinkedOpenHashMap<ChunkHolder> c2me$iteratedChunkHolders;

    @Unique
    private ObjectBidirectionalIterator<Long2ObjectMap.Entry<ChunkHolder>> c2me$saveChunksIterator;

    @Inject(method = "tick", at = @At("RETURN"))
    private void onTick(CallbackInfo ci) {
        if (this.c2me$saveChunksIterator == null || !this.c2me$saveChunksIterator.hasNext()) {
            c2me$resetSaveChunksIterator();
        }
    }

    @Unique
    private void c2me$resetSaveChunksIterator() {
        this.c2me$iteratedChunkHolders = this.chunkHolders;
        this.c2me$saveChunksIterator = this.c2me$iteratedChunkHolders.long2ObjectEntrySet().iterator();
    }

    @Override
    public boolean c2me$runOneChunkAutoSave() {
        if (!this.mainThreadExecutor.isOnThread()) throw new ConcurrentModificationException("runOneChunkAutoSave called async");
        if (this.world.isSavingDisabled()) return false;

        if (this.c2me$iteratedChunkHolders != this.chunkHolders) c2me$resetSaveChunksIterator();

        for (int i = 0; i < c2me$MAX_SEARCH_PER_CALL && this.c2me$saveChunksIterator.hasNext(); i++) {
            final Long2ObjectMap.Entry<ChunkHolder> entry = this.c2me$saveChunksIterator.next();
            if (entry.getValue() == null || !this.currentChunkHolders.containsKey(entry.getLongKey())) continue;
            if (this.save(entry.getValue())) return true;
        }

        return false;
    }

}
