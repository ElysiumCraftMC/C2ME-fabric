package com.ishland.c2me.notickvd.common;

import com.ishland.c2me.base.common.structs.DynamicPriorityQueue;
import com.ishland.c2me.base.mixin.access.IThreadedAnvilChunkStorage;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ChunkTicketManager;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.ChunkPosDistanceLevelPropagator;
import org.slf4j.Logger;

import java.util.Comparator;
import java.util.concurrent.CompletableFuture;

public class PlayerNoTickDistanceMap extends ChunkPosDistanceLevelPropagator {

    private static final Logger LOGGER = LogUtils.getLogger();
    public static final ChunkTicketType<ChunkPos> TICKET_TYPE = ChunkTicketType.create("c2me_no_tick_vd", Comparator.comparingLong(ChunkPos::toLong));

    private static final int MAX_DISTANCE = 251;

    private final LongSet sourceChunks = new LongOpenHashSet();
    private final Long2IntOpenHashMap distanceFromNearestPlayer = new Long2IntOpenHashMap();
    private final DynamicPriorityQueue<ChunkPos> pendingTicketAdds = new DynamicPriorityQueue<>(MAX_DISTANCE + 1);
    private final LongOpenHashSet pendingTicketRemoves = new LongOpenHashSet();
    private final LongOpenHashSet managedChunkTickets = new LongOpenHashSet();
    private final ReferenceArrayList<CompletableFuture<Void>> chunkLoadFutures = new ReferenceArrayList<>();
    private boolean hasTicketUpdatesBetweenTicks = false;

    private final ChunkTicketManager chunkTicketManager;
    private final NoTickSystem noTickSystem;
    private volatile int viewDistance;
    private volatile int pendingTicketUpdatesCount = 0; // for easier access concurrently

    public PlayerNoTickDistanceMap(ChunkTicketManager chunkTicketManager, NoTickSystem noTickSystem) {
        super(MAX_DISTANCE, 16, 256);
        this.chunkTicketManager = chunkTicketManager;
        this.noTickSystem = noTickSystem;
        this.distanceFromNearestPlayer.defaultReturnValue(MAX_DISTANCE);
        this.setViewDistance(12);
    }

    @Override
    protected int getInitialLevel(long chunkPos) {
        return this.sourceChunks.contains(chunkPos) ? 249 - viewDistance : Integer.MAX_VALUE;
    }

    @Override
    protected int getLevel(long chunkPos) {
        return this.distanceFromNearestPlayer.get(chunkPos);
    }

    @Override
    protected void setLevel(long chunkPos, int level) {
        if (level > 249) {
            if (this.distanceFromNearestPlayer.containsKey(chunkPos)) {
                this.pendingTicketAdds.remove(new ChunkPos(chunkPos));
                this.pendingTicketRemoves.add(chunkPos);
                this.distanceFromNearestPlayer.remove(chunkPos);
            }
        } else {
            if (!this.distanceFromNearestPlayer.containsKey(chunkPos)) {
                this.pendingTicketRemoves.remove(chunkPos);
                this.pendingTicketAdds.enqueue(new ChunkPos(chunkPos), level);
            } else {
                this.pendingTicketAdds.changePriority(new ChunkPos(chunkPos), level);
            }
            this.distanceFromNearestPlayer.put(chunkPos, level);
        }
    }

    public void addSource(ChunkPos chunkPos) {
        this.updateLevel(chunkPos.toLong(), 249 - this.viewDistance, true);
        this.sourceChunks.add(chunkPos.toLong());
    }

    public void removeSource(ChunkPos chunkPos) {
        this.updateLevel(chunkPos.toLong(), Integer.MAX_VALUE, false);
        this.sourceChunks.remove(chunkPos.toLong());
    }

    public boolean update() {
        if (this.getPendingUpdateCount() == 0) return false;
        this.applyPendingUpdates(Integer.MAX_VALUE);
        this.pendingTicketUpdatesCount = this.pendingTicketAdds.size() + this.pendingTicketRemoves.size();
        return true;
    }

    /**
     * @return whether the set of managed chunks is changed since the last call
     */
    boolean runPendingTicketUpdates(ThreadedAnvilChunkStorage tacs) {
        final boolean hasUpdates = runPendingTicketUpdates0(tacs) || this.hasTicketUpdatesBetweenTicks;
        this.hasTicketUpdatesBetweenTicks = false;
        return hasUpdates;
    }

    private boolean runPendingTicketUpdates0(ThreadedAnvilChunkStorage tacs) {
        boolean hasUpdates = false;

        final LongIterator removes = this.pendingTicketRemoves.iterator();
        while (removes.hasNext()) {
            final long pos = removes.nextLong();
            if (this.managedChunkTickets.remove(pos)) {
                removeTicket(new ChunkPos(pos));
                hasUpdates = true;
            }
        }
        this.pendingTicketRemoves.clear();

        this.chunkLoadFutures.removeIf(CompletableFuture::isDone);
        while (this.chunkLoadFutures.size() < Config.maxConcurrentChunkLoads) {
            final ChunkPos pos = this.pendingTicketAdds.dequeue();
            if (pos == null) break;
            if (this.managedChunkTickets.add(pos.toLong())) {
                this.chunkLoadFutures.add(loadChunk(tacs, pos));
                hasUpdates = true;
            }
        }

        this.pendingTicketUpdatesCount = this.pendingTicketAdds.size() + this.pendingTicketRemoves.size();
        return hasUpdates;
    }

    private void removeTicket(ChunkPos pos) {
        this.noTickSystem.mainBeforeTicketTicks.add(() -> this.chunkTicketManager.removeTicketWithLevel(TICKET_TYPE, pos, 33, pos));
    }

    /**
     * @return completed when the chunk is loaded, cancelled or failed to load
     */
    private CompletableFuture<Void> loadChunk(ThreadedAnvilChunkStorage tacs, ChunkPos pos) {
        final CompletableFuture<Void> future = CompletableFuture
                .runAsync(() -> this.chunkTicketManager.addTicketWithLevel(TICKET_TYPE, pos, 33, pos), this.noTickSystem.mainBeforeTicketTicks::add)
                .thenComposeAsync(unused -> {
                    final ChunkHolder holder = ((IThreadedAnvilChunkStorage) tacs).getCurrentChunkHolders().get(pos.toLong());
                    return holder != null ? holder.getAccessibleFuture() : CompletableFuture.completedFuture(null);
                }, this.noTickSystem.mainAfterTicketTicks::add)
                .handle((unused, throwable) -> null);
        future.thenRunAsync(() -> {
            // don't wait for the next tick to load more chunks
            if (this.runPendingTicketUpdates0(tacs)) this.hasTicketUpdatesBetweenTicks = true;
        }, this.noTickSystem.executor);
        return future;
    }

    public void setViewDistance(int viewDistance) {
        this.viewDistance = MathHelper.clamp(viewDistance, 3, 249);
        for (long source : sourceChunks.toLongArray()) {
            removeSource(new ChunkPos(source));
            addSource(new ChunkPos(source));
        }
    }

    public int getPendingTicketUpdatesCount() {
        return this.pendingTicketUpdatesCount;
    }

    public LongSet getChunks() {
        return managedChunkTickets;
    }

}
