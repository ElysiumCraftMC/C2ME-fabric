package com.ishland.c2me.base.common.scheduler;

import com.ishland.c2me.base.common.structs.DynamicPriorityQueue;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.util.math.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executor;

/**
 * Unless noted otherwise, the state is only accessed on the executor
 */
public class SchedulingManager {

    private static final Logger LOGGER = LoggerFactory.getLogger("C2ME Scheduler");

    public static final int MAX_LEVEL = ThreadedAnvilChunkStorage.MAX_LEVEL + 1;
    private static final int SYNC_LOAD_RADIUS = 8;

    private final DynamicPriorityQueue<ScheduledTask> queue = new DynamicPriorityQueue<>(MAX_LEVEL + 1);
    private final Long2ReferenceOpenHashMap<ObjectArraySet<ScheduledTask>> pos2Tasks = new Long2ReferenceOpenHashMap<>();
    private final Long2IntOpenHashMap prioritiesFromLevel = new Long2IntOpenHashMap();
    private final NeighborLockingManager neighborLockingManager = new NeighborLockingManager();
    private int runningCount = 0;
    private boolean isExecutionScheduled = false;
    private ChunkPos currentSyncLoad = null;

    // only accessed on the server thread
    private boolean isConsolidatingLevelUpdates = false;
    private LongArrayList consolidatedPositions = new LongArrayList();
    private IntArrayList consolidatedLevels = new IntArrayList();

    private final Executor executor;
    private final int maxRunning;

    {
        prioritiesFromLevel.defaultReturnValue(MAX_LEVEL);
    }

    /**
     * @param executor must execute tasks one by one in submission order
     */
    public SchedulingManager(Executor executor, int maxRunning) {
        this.executor = executor;
        this.maxRunning = maxRunning;
    }

    /**
     * Can be called from any thread
     */
    public void enqueue(ScheduledTask task) {
        this.executor.execute(() -> {
            if (task.isAsync()) {
                tryRun(task);
            } else {
                final long pos = task.centerPos();
                queue.enqueue(task, getPriority(pos));
                pos2Tasks.computeIfAbsent(pos, unused -> new ObjectArraySet<>()).add(task);
                scheduleExecution();
            }
        });
    }

    /**
     * Must be called on the server thread
     */
    public void updatePriorityFromLevel(long pos, int level) {
        if (this.isConsolidatingLevelUpdates) {
            this.consolidatedPositions.add(pos);
            this.consolidatedLevels.add(level);
        } else {
            this.executor.execute(() -> updatePriorityFromLevel0(pos, level));
        }
    }

    /**
     * Submits all level updates at once when set to false. Must be called on the server thread.
     */
    public void setConsolidatingLevelUpdates(boolean value) {
        this.isConsolidatingLevelUpdates = value;
        if (value || this.consolidatedPositions.isEmpty()) return;
        final LongArrayList positions = this.consolidatedPositions;
        final IntArrayList levels = this.consolidatedLevels;
        this.consolidatedPositions = new LongArrayList();
        this.consolidatedLevels = new IntArrayList();
        this.executor.execute(() -> {
            for (int i = 0; i < positions.size(); i++) {
                updatePriorityFromLevel0(positions.getLong(i), levels.getInt(i));
            }
        });
    }

    private void updatePriorityFromLevel0(long pos, int level) {
        if (prioritiesFromLevel.get(pos) == level) return;
        if (level < MAX_LEVEL) {
            prioritiesFromLevel.put(pos, level);
        } else {
            prioritiesFromLevel.remove(pos);
        }
        updatePriorityInternal(pos);
    }

    private int getPriority(long pos) {
        final int fromLevel = prioritiesFromLevel.get(pos);
        if (currentSyncLoad == null) return fromLevel;
        final int distance = Math.max(
                Math.abs(ChunkPos.getPackedX(pos) - currentSyncLoad.x),
                Math.abs(ChunkPos.getPackedZ(pos) - currentSyncLoad.z)
        );
        return distance <= SYNC_LOAD_RADIUS ? Math.min(fromLevel, distance) : fromLevel;
    }

    private void updatePriorityInternal(long pos) {
        final ObjectArraySet<ScheduledTask> tasks = this.pos2Tasks.get(pos);
        if (tasks != null) {
            final int priority = getPriority(pos);
            for (ScheduledTask task : tasks) {
                queue.changePriority(task, priority);
            }
        }
    }

    /**
     * Can be called from any thread
     */
    public void setCurrentSyncLoad(ChunkPos pos) {
        executor.execute(() -> {
            final ChunkPos lastSyncLoad = this.currentSyncLoad;
            this.currentSyncLoad = pos;
            if (lastSyncLoad != null) updateSyncLoadInternal(lastSyncLoad);
            if (pos != null) updateSyncLoadInternal(pos);
        });
    }

    private void updateSyncLoadInternal(ChunkPos pos) {
        for (int xOff = -SYNC_LOAD_RADIUS; xOff <= SYNC_LOAD_RADIUS; xOff++) {
            for (int zOff = -SYNC_LOAD_RADIUS; zOff <= SYNC_LOAD_RADIUS; zOff++) {
                updatePriorityInternal(ChunkPos.toLong(pos.x + xOff, pos.z + zOff));
            }
        }
    }

    public NeighborLockingManager getNeighborLockingManager() {
        return this.neighborLockingManager;
    }

    public Executor getExecutor() {
        return executor;
    }

    /**
     * Queued behind the tasks that are already submitted, so that everything enqueued together is ordered by priority
     */
    private void scheduleExecution() {
        if (this.isExecutionScheduled || this.runningCount >= this.maxRunning) return;
        this.isExecutionScheduled = true;
        this.executor.execute(() -> {
            this.isExecutionScheduled = false;
            while (this.runningCount < this.maxRunning) {
                final ScheduledTask task = this.queue.dequeue();
                if (task == null) break;
                removeFromPos2Tasks(task);
                tryRun(task);
            }
        });
    }

    private void tryRun(ScheduledTask task) {
        try {
            if (!task.tryPrepare()) return;
            if (task.isAsync()) {
                task.runTask(() -> {
                });
            } else {
                this.runningCount++;
                task.runTask(() -> {
                    this.runningCount--;
                    scheduleExecution();
                });
            }
        } catch (Throwable t) {
            LOGGER.error("Error while running task {}", task, t);
        }
    }

    private void removeFromPos2Tasks(ScheduledTask task) {
        final ObjectArraySet<ScheduledTask> tasks = this.pos2Tasks.get(task.centerPos());
        tasks.remove(task);
        if (tasks.isEmpty()) this.pos2Tasks.remove(task.centerPos());
    }

}
