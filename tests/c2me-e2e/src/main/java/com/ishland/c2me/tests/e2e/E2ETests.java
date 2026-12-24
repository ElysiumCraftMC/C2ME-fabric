package com.ishland.c2me.tests.e2e;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.google.common.base.Preconditions;
import com.ishland.c2me.base.common.GlobalExecutors;
import com.ishland.c2me.base.common.config.Updaters;
import com.ishland.c2me.base.common.scheduler.NeighborLockingTask;
import com.ishland.c2me.base.common.scheduler.SchedulingManager;
import com.ishland.c2me.base.mixin.access.IServerChunkManager;
import com.ishland.c2me.base.mixin.access.IThreadedAnvilChunkStorage;
import com.ishland.c2me.opts.worldgen.general.common.random_instances.RandomUtils;
import com.ishland.c2me.opts.worldgen.general.common.random_instances.SimplifiedAtomicSimpleRandom;
import com.ishland.c2me.rewrites.chunkio.common.C2MEStorageThread;
import com.mojang.datafixers.util.Either;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtInt;
import net.minecraft.nbt.scanner.NbtScanQuery;
import net.minecraft.nbt.scanner.SelectiveNbtCollector;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.structure.StructureContext;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.Unit;
import net.minecraft.util.Util;
import net.minecraft.util.function.BooleanBiFunction;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3i;
import net.minecraft.util.math.intprovider.ConstantIntProvider;
import net.minecraft.util.math.random.CheckedRandom;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.registry.Registry;
import net.minecraft.util.registry.RegistryKey;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.util.thread.ThreadExecutor;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.EmptyBlockView;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.gen.blockpredicate.BlockPredicate;
import net.minecraft.world.gen.stateprovider.BlockStateProvider;
import net.minecraft.world.gen.stateprovider.BlockStateProviderType;
import net.minecraft.world.gen.stateprovider.RandomizedIntBlockStateProvider;
import net.minecraft.world.gen.structure.Structure;
import net.minecraft.world.gen.structure.StructureKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Regression tests that need a running server, see runE2eC2MEServer
 */
public class E2ETests {

    private static final Logger LOGGER = LoggerFactory.getLogger("C2ME E2E");
    private static final ChunkTicketType<Unit> TICKET = ChunkTicketType.create("c2me_e2e", (a, b) -> 0);
    private static final long TEST_TIMEOUT_MILLIS = 300_000;

    private interface Test {
        void run(MinecraftServer server) throws Throwable;
    }

    private static final Map<String, Test> TESTS = new LinkedHashMap<>();

    static {
        TESTS.put("storage_overlapping_writes", E2ETests::storageOverlappingWrites);
        TESTS.put("storage_read_after_write", E2ETests::storageReadAfterWrite);
        TESTS.put("storage_removal", E2ETests::storageRemoval);
        TESTS.put("storage_scan_pending_write", E2ETests::storageScanPendingWrite);
        TESTS.put("combined_futures_fail_fast", E2ETests::combinedFuturesFailFast);
        TESTS.put("random_parity", E2ETests::randomParity);
        TESTS.put("stronghold_parallel_parity", server -> structureParity(server, server.getOverworld(), StructureKeys.STRONGHOLD));
        TESTS.put("fortress_parallel_parity", server -> structureParity(server, server.getWorld(net.minecraft.world.World.NETHER), StructureKeys.FORTRESS));
        TESTS.put("randomized_int_provider", E2ETests::randomizedIntProvider);
        TESTS.put("chunk_region_null_status", E2ETests::chunkRegionNullStatus);
        TESTS.put("chunk_region_item_drops", E2ETests::chunkRegionItemDrops);
        TESTS.put("async_access_is_rejected", E2ETests::asyncAccessIsRejected);
        TESTS.put("tasks_are_queued_during_shutdown", E2ETests::tasksAreQueuedDuringShutdown);
        TESTS.put("config_migration", E2ETests::configMigration);
        TESTS.put("scheduler_locks_and_limits", E2ETests::schedulerLocksAndLimits);
        TESTS.put("scheduler_priorities", E2ETests::schedulerPriorities);
        TESTS.put("full_cube_shape_cache", E2ETests::fullCubeShapeCache);
        TESTS.put("offset_predicates", E2ETests::offsetPredicates);
        TESTS.put("light_updates_reach_players", E2ETests::lightUpdatesReachPlayers);
        TESTS.put("simulation_distance", E2ETests::simulationDistance);
        TESTS.put("poi_data_survives_reload", E2ETests::poiDataSurvivesReload);
        TESTS.put("autosave_respects_save_off", E2ETests::autosaveRespectsSaveOff);
        TESTS.put("reload_while_saving", E2ETests::reloadWhileSaving);
        TESTS.put("pending_saves_are_limited", E2ETests::pendingSavesAreLimited);
        TESTS.put("block_entities_survive_failed_serialization", E2ETests::blockEntitiesSurviveFailedSerialization);
        TESTS.put("block_entities_survive_late_saving_future", E2ETests::blockEntitiesSurviveLateSavingFuture);
        TESTS.put("proto_chunk_is_saved_after_late_saving_future", E2ETests::protoChunkIsSavedAfterLateSavingFuture);
        TESTS.put("proto_chunk_reload_waits_for_save", E2ETests::protoChunkReloadWaitsForSave);
        TESTS.put("border_chunk_updates_are_flushed", E2ETests::borderChunkUpdatesAreFlushed);
        TESTS.put("pending_write_is_not_modified_by_loading", E2ETests::pendingWriteIsNotModifiedByLoading);
        TESTS.put("cancelled_chunk_load_in_progress", E2ETests::cancelledChunkLoadInProgress);
        TESTS.put("cancelled_chunk_loads", E2ETests::cancelledChunkLoads);
        TESTS.put("flush_with_pending_entity_chunks", E2ETests::flushWithPendingEntityChunks);
        TESTS.put("saving_future_survives_failure", E2ETests::savingFutureSurvivesFailure);
        TESTS.put("corrupted_chunk_is_not_overwritten", E2ETests::corruptedChunkIsNotOverwritten);
    }

    public static void run(MinecraftServer server) {
        final String only = System.getProperty("c2me.e2e.only");
        final AtomicReference<String> current = new AtomicReference<>();
        final Thread serverThread = Thread.currentThread();
        final List<String> failed = new ArrayList<>();
        int passed = 0;
        for (Map.Entry<String, Test> entry : TESTS.entrySet()) {
            final String name = entry.getKey();
            if (only != null && !List.of(only.split(",")).contains(name)) continue;
            LOGGER.info("[E2E] RUN  {}", name);
            current.set(name);
            final Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep(TEST_TIMEOUT_MILLIS);
                } catch (InterruptedException e) {
                    return;
                }
                final Throwable stack = new Throwable("Server thread is stuck");
                stack.setStackTrace(serverThread.getStackTrace());
                LOGGER.error("[E2E] FAIL {} (timed out)", name, stack);
                LOGGER.error("[E2E] ABORTED, previously failed: {}", failed);
                Runtime.getRuntime().halt(1);
            }, "E2E watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
            try {
                entry.getValue().run(server);
                LOGGER.info("[E2E] PASS {}", name);
                passed++;
            } catch (Throwable t) {
                LOGGER.error("[E2E] FAIL {}", name, t);
                failed.add(name);
            } finally {
                watchdog.interrupt();
            }
        }
        LOGGER.info("[E2E] DONE: {} passed, {} failed {}", passed, failed.size(), failed);
        if (!failed.isEmpty()) Runtime.getRuntime().halt(1);
        server.stop(false);
    }

    // ---- storage

    private static NbtCompound payload(int version, int size) {
        final NbtCompound nbt = new NbtCompound();
        nbt.putInt("version", version);
        final byte[] bytes = new byte[size];
        new java.util.Random(version).nextBytes(bytes);
        nbt.putByteArray("payload", bytes);
        return nbt;
    }

    private static void withStorage(StorageTest test) throws Exception {
        final Path directory = Files.createTempDirectory("c2me-e2e");
        final C2MEStorageThread storage = new C2MEStorageThread(directory, false, "e2e");
        try {
            test.run(storage);
        } finally {
            storage.close().get(30, TimeUnit.SECONDS);
        }
    }

    private interface StorageTest {
        void run(C2MEStorageThread storage) throws Exception;
    }

    private static int readVersion(C2MEStorageThread storage, long pos) throws Exception {
        final NbtCompound nbt = storage.getChunkData(pos, null).get(30, TimeUnit.SECONDS);
        return nbt == null ? -1 : nbt.getInt("version");
    }

    private static void storageOverlappingWrites(MinecraftServer server) throws Exception {
        withStorage(storage -> {
            int lost = 0;
            for (int i = 0; i < 200; i++) {
                final long pos = ChunkPos.toLong(i % 32, i / 32);
                storage.setChunkData(pos, payload(1, 64 * 1024));
                Thread.sleep(i % 4);
                storage.setChunkData(pos, payload(2, 1024 * 1024)); // finishes after the previous one
                storage.flush(true).get(30, TimeUnit.SECONDS);
                if (readVersion(storage, pos) != 2) lost++;
            }
            Preconditions.checkState(lost == 0, "%s of 200 chunks lost their latest write", lost);
        });
    }

    private static void storageReadAfterWrite(MinecraftServer server) throws Exception {
        withStorage(storage -> {
            int stale = 0;
            for (int version = 0; version < 20_000; version++) {
                storage.setChunkData(ChunkPos.toLong(0, 0), payload(version, 16));
                if (readVersion(storage, ChunkPos.toLong(0, 0)) != version) stale++;
            }
            Preconditions.checkState(stale == 0, "%s of 20000 reads returned outdated data", stale);
        });
    }

    private static void storageRemoval(MinecraftServer server) throws Exception {
        withStorage(storage -> {
            for (int i = 0; i < 200; i++) {
                final long pos = ChunkPos.toLong(i % 32, i / 32);
                storage.setChunkData(pos, payload(1, 64 * 1024));
                storage.setChunkData(pos, (NbtCompound) null);
                Preconditions.checkState(readVersion(storage, pos) == -1, "Read a removed chunk");
                storage.flush(true).get(30, TimeUnit.SECONDS);
                Preconditions.checkState(readVersion(storage, pos) == -1, "Removed chunk came back after flushing");
                storage.setChunkData(pos, (NbtCompound) null);
                storage.setChunkData(pos, payload(2, 16));
                storage.flush(true).get(30, TimeUnit.SECONDS);
                Preconditions.checkState(readVersion(storage, pos) == 2, "Chunk written after removal is lost");
            }
        });
    }

    private static void storageScanPendingWrite(MinecraftServer server) throws Exception {
        withStorage(storage -> {
            int missed = 0;
            for (int i = 0; i < 100; i++) {
                final long pos = ChunkPos.toLong(i, 0);
                storage.setChunkData(pos, payload(1, 1024 * 1024));
                final SelectiveNbtCollector collector = new SelectiveNbtCollector(new NbtScanQuery(NbtInt.TYPE, "version"));
                storage.getChunkData(pos, collector).get(30, TimeUnit.SECONDS);
                if (!(collector.getRoot() instanceof NbtCompound nbt) || nbt.getInt("version") != 1) missed++;
            }
            Preconditions.checkState(missed == 0, "%s of 100 scans didn't see the pending write", missed);
        });
    }

    private static void combinedFuturesFailFast(MinecraftServer server) {
        final CompletableFuture<Object> pending = new CompletableFuture<>();
        final CompletableFuture<Object> failed = CompletableFuture.failedFuture(new RuntimeException("expected"));
        Preconditions.checkState(Util.combine(List.of(pending, failed)).isCompletedExceptionally(), "combine() waits for other futures after a failure");
        Preconditions.checkState(Util.combineCancellable(List.of(pending, failed)).isCompletedExceptionally(), "combineCancellable() waits for other futures after a failure");
        Preconditions.checkState(pending.isCancelled(), "combineCancellable() doesn't cancel other futures");
    }

    // ---- world generation

    private static void randomParity(MinecraftServer server) {
        for (long seed : new long[]{0L, 1L, -1L, 42L, 8675309L, Long.MIN_VALUE}) {
            final CheckedRandom.Splitter splitter = new CheckedRandom.Splitter(seed);
            final Random reused = RandomUtils.getRandom(splitter);
            for (int i = 0; i < 100; i++) {
                RandomUtils.derive(splitter, reused, i, i * 3, i * 7);
                assertSameSequence("derive", splitter.split(i, i * 3, i * 7), reused);
            }
            assertSameSequence("SimplifiedAtomicSimpleRandom", new CheckedRandom(seed), new SimplifiedAtomicSimpleRandom(seed));
        }
    }

    private static void assertSameSequence(String name, Random expected, Random actual) {
        for (int i = 0; i < 8; i++) {
            final long a = expected.nextLong();
            final long b = actual.nextLong();
            Preconditions.checkState(a == b, "%s differs from vanilla: expected %s but got %s", name, a, b);
        }
    }

    private static void structureParity(MinecraftServer server, ServerWorld world, RegistryKey<Structure> key) throws Exception {
        final Structure structure = world.getRegistryManager().get(Registry.STRUCTURE_KEY).getOrThrow(key);
        final StructureContext context = StructureContext.from(world);
        final int count = 512;
        final String[] expected = new String[count];
        for (int i = 0; i < count; i++) expected[i] = createStructure(world, structure, context, i);
        final ExecutorService executor = Executors.newFixedThreadPool(16);
        try {
            int different = 0;
            Throwable error = null;
            for (int round = 0; round < 4; round++) {
                final List<Future<String>> futures = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    final int index = i;
                    futures.add(executor.submit(() -> createStructure(world, structure, context, index)));
                }
                for (int i = 0; i < count; i++) {
                    try {
                        if (!expected[i].equals(futures.get(i).get(60, TimeUnit.SECONDS))) different++;
                    } catch (java.util.concurrent.ExecutionException e) {
                        error = e;
                        different++;
                    }
                }
            }
            if (different != 0) throw new IllegalStateException(different + " of " + count * 4 + " structures differ when generated in parallel", error);
        } finally {
            executor.shutdownNow();
        }
    }

    private static String createStructure(ServerWorld world, Structure structure, StructureContext context, int index) {
        final ChunkPos pos = new ChunkPos(index * 40, index * -24);
        final StructureStart start = structure.createStructureStart(
                world.getRegistryManager(), world.getChunkManager().getChunkGenerator(), world.getChunkManager().getChunkGenerator().getBiomeSource(),
                world.getChunkManager().getNoiseConfig(), world.getStructureTemplateManager(), world.getSeed(), pos, 0, world, biome -> true
        );
        Preconditions.checkState(start.hasChildren(), "Structure failed to generate");
        return start.toNbt(context, pos).toString();
    }

    private static void randomizedIntProvider(MinecraftServer server) throws Exception {
        // both have an int property named "age", but these are different properties
        final BlockState first = Blocks.SWEET_BERRY_BUSH.getDefaultState();
        final BlockState second = Blocks.CAVE_VINES.getDefaultState();
        final RandomizedIntBlockStateProvider provider = new RandomizedIntBlockStateProvider(new BlockStateProvider() {
            @Override
            protected BlockStateProviderType<?> getType() {
                throw new UnsupportedOperationException();
            }

            @Override
            public BlockState getBlockState(Random random, BlockPos pos) {
                return (pos.getX() & 1) == 0 ? first : second;
            }
        }, "age", ConstantIntProvider.create(2));
        runInParallel(8, thread -> {
            for (int i = 0; i < 100_000; i++) {
                final BlockState state = provider.getBlockState(null, new BlockPos(thread + i, 0, 0));
                Preconditions.checkState(state.toString().contains("age=2"), "Unexpected state %s", state);
            }
        });
    }

    private interface ParallelTask {
        void run(int thread) throws Exception;
    }

    private static void runInParallel(int threads, ParallelTask task) throws Exception {
        final ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int thread = i;
                futures.add(executor.submit(() -> {
                    task.run(thread);
                    return null;
                }));
            }
            for (Future<?> future : futures) future.get(60, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private static void chunkRegionNullStatus(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final Chunk chunk = world.getChunk(0, 0);
        final ChunkRegion region = new ChunkRegion(world, List.of(chunk), null, 0); // done by some mods
        Preconditions.checkState(region.getChunk(0, 0) == chunk);
    }

    private static void chunkRegionItemDrops(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final Chunk chunk = world.getChunk(0, 0);
        final BlockPos pos = new BlockPos(8, 200, 8);
        world.setBlockState(pos, Blocks.DIAMOND_BLOCK.getDefaultState());
        final ChunkRegion region = new ChunkRegion(world, List.of(chunk), ChunkStatus.FEATURES, 0);
        final Box box = new Box(pos).expand(4);
        final Thread serverThread = Thread.currentThread();
        runInParallel(1, thread -> {
            Preconditions.checkState(Thread.currentThread() != serverThread);
            region.breakBlock(pos, true, null, 512);
        });
        pump(server, 200, () -> false);
        Preconditions.checkState(world.getBlockState(pos).isAir(), "Block isn't broken");
        Preconditions.checkState(world.getEntitiesByClass(ItemEntity.class, box, entity -> true).isEmpty(), "Item is dropped from a worldgen thread");
    }

    // ---- threading

    private static void asyncAccessIsRejected(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final Entity entity = EntityType.ARMOR_STAND.create(world);
        entity.setPosition(8, 200, 8);
        assertRejected("save", () -> server.save(true, false, false));
        assertRejected("saveAll", () -> server.saveAll(true, false, false));
        assertRejected("loadEntity", () -> world.getChunkManager().loadEntity(entity));
        assertRejected("unloadEntity", () -> world.getChunkManager().unloadEntity(entity));
    }

    private static void assertRejected(String name, Runnable action) {
        Throwable throwable = null;
        try {
            CompletableFuture.runAsync(action, Executors.newSingleThreadExecutor(r -> {
                final Thread thread = new Thread(r);
                thread.setDaemon(true);
                return thread;
            })).get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throwable = e.getCause();
        } catch (Exception e) {
            throwable = e;
        }
        if (!(throwable instanceof ConcurrentModificationException)) throw new IllegalStateException(name + " is not rejected off-thread", throwable);
    }

    private static void tasksAreQueuedDuringShutdown(MinecraftServer server) throws Exception {
        final Field stopped = MinecraftServer.class.getDeclaredField("stopped");
        stopped.setAccessible(true);
        final AtomicReference<Thread> ranOn = new AtomicReference<>();
        stopped.set(server, true);
        try {
            runInParallel(1, thread -> server.execute(() -> ranOn.set(Thread.currentThread())));
            final long deadline = System.currentTimeMillis() + 5000;
            server.runTasks(() -> ranOn.get() != null || System.currentTimeMillis() > deadline);
        } finally {
            stopped.set(server, false);
        }
        Preconditions.checkState(ranOn.get() == Thread.currentThread(), "Task ran on %s", ranOn.get());
    }

    private static void savingFutureSurvivesFailure(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final WorldChunk chunk = load(server, world, new ChunkPos(300, 100));
        combineSavingFuture(getHolder(world, chunk.getPos()), CompletableFuture.failedFuture(new RuntimeException("expected")));
        unload(world, chunk.getPos());
        Preconditions.checkState(pump(server, 10_000, () -> isUnloaded(world, chunk)), "A failure prevents the chunk from being saved and unloaded");
    }

    private static int getChunksToUnload(ThreadedAnvilChunkStorage tacs) {
        try {
            final Field field = ThreadedAnvilChunkStorage.class.getDeclaredField("chunksToUnload");
            field.setAccessible(true);
            return ((java.util.Map<?, ?>) field.get(tacs)).size();
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static void combineSavingFuture(ChunkHolder holder, CompletableFuture<?> future) throws ReflectiveOperationException {
        final Method method = ChunkHolder.class.getDeclaredMethod("combineSavingFuture", String.class, CompletableFuture.class);
        method.setAccessible(true);
        method.invoke(holder, "e2e", future);
    }

    private static void corruptedChunkIsNotOverwritten(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final ThreadedAnvilChunkStorage tacs = world.getChunkManager().threadedAnvilChunkStorage;
        final ChunkPos pos = new ChunkPos(300, 420);
        final WorldChunk chunk = load(server, world, pos);
        unload(world, pos);
        Preconditions.checkState(pump(server, 60_000, () -> isUnloaded(world, chunk)), "Chunk doesn't unload");
        tacs.completeAll();
        final NbtCompound corrupted = tacs.getNbt(pos).get(30, TimeUnit.SECONDS).orElseThrow().copy();
        for (NbtElement section : corrupted.getList("sections", NbtElement.COMPOUND_TYPE)) {
            ((NbtCompound) section).put("block_states", new NbtCompound());
        }
        tacs.setNbt(pos, corrupted);

        world.getChunkManager().addTicket(TICKET, pos, 0, Unit.INSTANCE);
        ((IServerChunkManager) world.getChunkManager()).invokeTick();
        final ChunkHolder holder = getHolder(world, pos);
        final ChunkPos neighbor = new ChunkPos(pos.x + 1, pos.z);
        Preconditions.checkState(pump(server, 30_000, () -> holder.getAccessibleFuture().isDone()), "Corrupted chunk neither loads nor fails");
        Preconditions.checkState(holder.getAccessibleFuture().isCompletedExceptionally(), "Corrupted chunk is loaded");
        world.getChunkManager().tick(() -> true, true); // must not crash
        world.getChunkManager().addTicket(TICKET, neighbor, 1, Unit.INSTANCE); // requests the failed chunk again
        pump(server, 2_000, () -> false);
        world.getChunkManager().tick(() -> true, true);
        world.getChunkManager().removeTicket(TICKET, neighbor, 1, Unit.INSTANCE);
        unload(world, pos);
        Preconditions.checkState(pump(server, 30_000, () -> getHolder(world, pos) == null && holder.getSavingFuture().isDone()), "Chunk that failed to load doesn't unload");
        Preconditions.checkState(pump(server, 30_000, () -> getChunksToUnload(tacs) == 0), "%s chunks around the failed one are stuck unloading, which also prevents the server from stopping", getChunksToUnload(tacs));
        tacs.completeAll();
        final NbtCompound current = tacs.getNbt(pos).get(30, TimeUnit.SECONDS).orElseThrow();
        tacs.setNbt(pos, null);
        Preconditions.checkState(current.equals(corrupted), "Data of the chunk that failed to load is overwritten");
    }

    // ---- chunk loading and saving

    private static ChunkHolder getHolder(ServerWorld world, ChunkPos pos) {
        return ((IThreadedAnvilChunkStorage) world.getChunkManager().threadedAnvilChunkStorage).getCurrentChunkHolders().get(pos.toLong());
    }

    private static void tick(MinecraftServer server) {
        for (ServerWorld world : server.getWorlds()) world.getChunkManager().tick(() -> true, false);
    }

    /**
     * Keeps the server working until the condition is met
     *
     * @return whether the condition is met
     */
    private static boolean pump(MinecraftServer server, long timeoutMillis, BooleanSupplier condition) {
        final long deadline = System.currentTimeMillis() + timeoutMillis;
        long nextTick = 0;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) return false;
            if (System.currentTimeMillis() >= nextTick) {
                tick(server);
                nextTick = System.currentTimeMillis() + 20;
            }
            boolean hasWork = false;
            while (((ThreadExecutor<?>) ((IServerChunkManager) server.getOverworld().getChunkManager()).getMainThreadExecutor()).runTask()) hasWork = true;
            if (!server.runTask() && !hasWork) LockSupport.parkNanos(100_000);
        }
        return true;
    }

    private static WorldChunk load(MinecraftServer server, ServerWorld world, ChunkPos pos) {
        world.getChunkManager().addTicket(TICKET, pos, 0, Unit.INSTANCE);
        ((IServerChunkManager) world.getChunkManager()).invokeTick();
        final CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> future = getHolder(world, pos).getAccessibleFuture();
        Preconditions.checkState(pump(server, 60_000, future::isDone), "Chunk %s doesn't load", pos);
        return future.join().left().orElseThrow();
    }

    private static void unload(ServerWorld world, ChunkPos pos) {
        world.getChunkManager().removeTicket(TICKET, pos, 0, Unit.INSTANCE);
        ((IServerChunkManager) world.getChunkManager()).invokeTick();
    }

    private static boolean isUnloaded(ServerWorld world, WorldChunk chunk) {
        return getHolder(world, chunk.getPos()) == null && !isLoadedToWorld(chunk);
    }

    private static boolean isLoadedToWorld(WorldChunk chunk) {
        try {
            final Field field = WorldChunk.class.getDeclaredField("loadedToWorld");
            field.setAccessible(true);
            return field.getBoolean(chunk);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Occupies all workers until the returned latch is released
     */
    private static CountDownLatch blockWorkers() {
        final CountDownLatch latch = new CountDownLatch(1);
        for (int i = 0; i < GlobalExecutors.GLOBAL_EXECUTOR_PARALLELISM; i++) {
            GlobalExecutors.executor.execute(() -> {
                try {
                    latch.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
            });
        }
        return latch;
    }

    // ---- optimizations

    private static void configMigration(MinecraftServer server) {
        final CommentedConfig config = CommentedConfig.inMemory();
        config.set("version", 3L);
        config.set("asyncScheduling.enabled", false);
        config.set("generalOptimizations.doMidTickChunkTasks", false);
        Updaters.update(config);
        Preconditions.checkState(config.get("threadedWorldGen.asyncScheduling") == Boolean.FALSE, "asyncScheduling isn't migrated");
        Preconditions.checkState(config.getInt("generalOptimizations.midTickChunkTasksInterval") == -1, "doMidTickChunkTasks isn't migrated");
        Preconditions.checkState(config.getLong("version") == 3, "Config version is changed");

        final CommentedConfig untouched = CommentedConfig.inMemory();
        untouched.set("version", 3L);
        untouched.set("generalOptimizations.doMidTickChunkTasks", "default");
        Updaters.update(untouched);
        Preconditions.checkState(!untouched.contains("generalOptimizations.midTickChunkTasksInterval"), "Default value is migrated");
    }

    private static NeighborLockingTask<Void> schedule(SchedulingManager manager, ChunkPos pos, int radius, boolean async, BooleanSupplier isCancelled, Supplier<CompletableFuture<Void>> action) {
        final long[] locks = ChunkPos.stream(pos, radius).mapToLong(ChunkPos::toLong).toArray();
        return new NeighborLockingTask<>(manager, pos.toLong(), locks, isCancelled, action, pos.toString(), async);
    }

    private static void schedulerLocksAndLimits(MinecraftServer server) throws Exception {
        final int limit = 4;
        final SchedulingManager manager = new SchedulingManager(GlobalExecutors.asyncScheduler, limit);
        final Map<Long, Integer> owners = new ConcurrentHashMap<>();
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger maxRunning = new AtomicInteger();
        final AtomicInteger violations = new AtomicInteger();
        final AtomicInteger executed = new AtomicInteger();
        final List<NeighborLockingTask<Void>> tasks = new ArrayList<>();
        final List<NeighborLockingTask<Void>> cancelled = new ArrayList<>();
        final List<NeighborLockingTask<Void>> failing = new ArrayList<>();
        final java.util.Random random = new java.util.Random(0);
        for (int i = 0; i < 20_000; i++) {
            final int id = i;
            final ChunkPos pos = new ChunkPos(random.nextInt(24), random.nextInt(24));
            final int radius = random.nextInt(2);
            final boolean async = i % 7 == 0;
            if (i % 11 == 0) {
                cancelled.add(schedule(manager, pos, radius, async, () -> true, () -> {
                    violations.incrementAndGet();
                    return CompletableFuture.completedFuture(null);
                }));
            } else if (i % 13 == 0) {
                failing.add(schedule(manager, pos, radius, async, () -> false, () -> {
                    throw new IllegalStateException("expected");
                }));
            } else {
                tasks.add(schedule(manager, pos, radius, async, () -> false, () -> {
                    if (!async) maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
                    return CompletableFuture.runAsync(() -> {
                        ChunkPos.stream(pos, radius).forEach(p -> {
                            if (owners.put(p.toLong(), id) != null) violations.incrementAndGet();
                        });
                        Thread.yield();
                        ChunkPos.stream(pos, radius).forEach(p -> {
                            if (!owners.remove(p.toLong(), id)) violations.incrementAndGet();
                        });
                        executed.incrementAndGet();
                        if (!async) running.decrementAndGet();
                    }, GlobalExecutors.executor);
                }));
            }
            if (i % 100 == 0) manager.updatePriorityFromLevel(pos.toLong(), 30 + random.nextInt(10));
            if (i % 500 == 0) manager.setCurrentSyncLoad(i % 1000 == 0 ? pos : null);
        }
        manager.setCurrentSyncLoad(null);
        for (NeighborLockingTask<Void> task : tasks) task.getFuture().get(120, TimeUnit.SECONDS);
        for (List<NeighborLockingTask<Void>> failed : List.of(cancelled, failing)) {
            for (NeighborLockingTask<Void> task : failed) {
                Preconditions.checkState(task.getFuture().handle((unused, throwable) -> throwable != null).get(120, TimeUnit.SECONDS), "Task doesn't fail");
            }
        }
        Preconditions.checkState(executed.get() == tasks.size(), "Only %s of %s tasks are executed", executed.get(), tasks.size());
        Preconditions.checkState(violations.get() == 0, "%s violations", violations.get());
        Preconditions.checkState(maxRunning.get() <= limit, "%s tasks are running at once", maxRunning.get());
    }

    private static void schedulerPriorities(MinecraftServer server) throws Exception {
        final SchedulingManager manager = new SchedulingManager(GlobalExecutors.asyncScheduler, 1);
        final List<Integer> order = java.util.Collections.synchronizedList(new ArrayList<>());
        final CompletableFuture<Void> blocker = new CompletableFuture<>();
        schedule(manager, new ChunkPos(1000, 1000), 0, false, () -> false, () -> blocker);
        GlobalExecutors.asyncScheduler.submit(() -> {
        }).get(30, TimeUnit.SECONDS);
        final List<NeighborLockingTask<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            final int x = i;
            manager.updatePriorityFromLevel(ChunkPos.toLong(i * 20, 0), 40 - i);
            tasks.add(schedule(manager, new ChunkPos(i * 20, 0), 0, false, () -> false, () -> {
                order.add(x);
                return CompletableFuture.completedFuture(null);
            }));
        }
        manager.setCurrentSyncLoad(new ChunkPos(3 * 20 + 2, 1)); // close to the 4th task
        blocker.complete(null);
        for (NeighborLockingTask<Void> task : tasks) task.getFuture().get(30, TimeUnit.SECONDS);
        final List<Integer> expected = new ArrayList<>(List.of(3));
        for (int i = 29; i >= 0; i--) if (i != 3) expected.add(i);
        Preconditions.checkState(order.equals(expected), "Unexpected order %s", order);
    }

    private static void fullCubeShapeCache(MinecraftServer server) throws Exception {
        final List<VoxelShape> shapes = new ArrayList<>();
        for (BlockState state : Block.STATE_IDS) {
            shapes.add(state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN));
            shapes.add(state.getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN));
        }
        runInParallel(4, thread -> {
            for (int round = 0; round < 2; round++) {
                for (VoxelShape shape : shapes) {
                    final boolean expected = !VoxelShapes.matchesAnywhere(VoxelShapes.fullCube(), shape, BooleanBiFunction.NOT_SAME);
                    Preconditions.checkState(Block.isShapeFullCube(shape) == expected, "Unexpected result for %s", shape);
                }
            }
        });
    }

    private static void offsetPredicates(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final WorldChunk chunk = load(server, world, new ChunkPos(300, 540));
        final BlockPos pos = chunk.getPos().getCenterAtY(150);
        world.setBlockState(pos.up(), Blocks.GOLD_BLOCK.getDefaultState());
        final BlockPredicate gold = BlockPredicate.matchingBlocks(new Vec3i(0, 1, 0), Blocks.GOLD_BLOCK);
        final BlockPredicate stone = BlockPredicate.matchingBlocks(new Vec3i(0, 1, 0), Blocks.STONE);
        for (BlockPos test : List.of(pos, pos.mutableCopy())) {
            Preconditions.checkState(gold.test(world, test) && !stone.test(world, test), "Unexpected result of offset predicate");
            Preconditions.checkState(BlockPredicate.anyOf(stone, gold).test(world, test), "Unexpected result of anyOf");
            Preconditions.checkState(!BlockPredicate.allOf(gold, stone).test(world, test), "Unexpected result of allOf");
            Preconditions.checkState(test.equals(pos), "Position is modified");
        }
        unload(world, chunk.getPos());
    }

    private static void lightUpdatesReachPlayers(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final WorldChunk chunk = load(server, world, new ChunkPos(300, 580));
        final ChunkHolder holder = getHolder(world, chunk.getPos());
        final Field field = ChunkHolder.class.getDeclaredField("blockLightUpdateBits");
        field.setAccessible(true);
        final java.util.BitSet updates = (java.util.BitSet) field.get(holder);
        final BlockPos pos = chunk.getPos().getCenterAtY(200);
        final int bit = (pos.getY() >> 4) - world.getLightingProvider().getBottomY();
        for (BlockState state : List.of(Blocks.GLOWSTONE.getDefaultState(), Blocks.AIR.getDefaultState())) {
            updates.clear();
            chunk.setNeedsSaving(false);
            final boolean[] seen = new boolean[1]; // ticking sends the updates to players and clears them
            world.setBlockState(pos, state);
            Preconditions.checkState(pump(server, 30_000, () -> seen[0] |= updates.get(bit)), "Light update isn't recorded");
            Preconditions.checkState(world.getLightLevel(LightType.BLOCK, pos) == state.getLuminance(), "Unexpected light level");
        }
        unload(world, chunk.getPos());
    }

    private static void simulationDistance(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final var ticketManager = ((IServerChunkManager) world.getChunkManager()).getTicketManager();
        final ChunkPos pos = new ChunkPos(300, 660);
        final int[] radii = {0, 1, 2}; // border, ticking, entity ticking
        for (int radius : radii) {
            world.getChunkManager().addTicket(TICKET, pos, radius, Unit.INSTANCE);
            ((IServerChunkManager) world.getChunkManager()).invokeTick();
            Preconditions.checkState(ticketManager.shouldTickBlocks(pos.toLong()) == (radius >= 1), "Unexpected block ticking at radius %s", radius);
            Preconditions.checkState(ticketManager.shouldTickEntities(pos.toLong()) == (radius >= 2), "Unexpected entity ticking at radius %s", radius);
        }
        for (int radius : radii) world.getChunkManager().removeTicket(TICKET, pos, radius, Unit.INSTANCE);
        ((IServerChunkManager) world.getChunkManager()).invokeTick();
        Preconditions.checkState(!ticketManager.shouldTickBlocks(pos.toLong()), "Unloaded chunk is ticking");
    }

    private static void poiDataSurvivesReload(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final ChunkPos pos = new ChunkPos(300, 620);
        final BlockPos bell = pos.getCenterAtY(150);
        final BlockPos lectern = bell.up(20);
        load(server, world, pos);
        world.setBlockState(bell, Blocks.BELL.getDefaultState());
        for (int i = 0; i < 5; i++) {
            final int round = i;
            final WorldChunk chunk = (WorldChunk) world.getChunk(pos.x, pos.z);
            Preconditions.checkState(pump(server, 30_000, () -> world.getPointOfInterestStorage().getType(bell).isPresent()), "POI is missing in round %s", i);
            world.setBlockState(lectern, i % 2 == 0 ? Blocks.LECTERN.getDefaultState() : Blocks.AIR.getDefaultState());
            Preconditions.checkState(pump(server, 30_000, () -> world.getPointOfInterestStorage().getType(lectern).isPresent() == (round % 2 == 0)), "POI isn't updated in round %s", i);
            unload(world, pos);
            Preconditions.checkState(pump(server, 60_000, () -> isUnloaded(world, chunk)), "Chunk doesn't unload");
            load(server, world, pos);
            Preconditions.checkState(world.getPointOfInterestStorage().getType(bell).isPresent(), "POI data isn't loaded with the chunk");
            Preconditions.checkState(world.getPointOfInterestStorage().getType(lectern).isPresent() == (i % 2 == 0), "Outdated POI data in round %s", i);
        }
        unload(world, pos);
    }

    private static void autosaveRespectsSaveOff(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final WorldChunk chunk = load(server, world, new ChunkPos(100, 100));
        final var tacs = (com.ishland.c2me.opts.scheduling.common.idle_tasks.IThreadedAnvilChunkStorage) world.getChunkManager().threadedAnvilChunkStorage;
        final BooleanSupplier autosave = () -> {
            tacs.c2me$runOneChunkAutoSave();
            return !chunk.needsSaving();
        };
        world.savingDisabled = true;
        try {
            chunk.setNeedsSaving(true);
            Preconditions.checkState(!pump(server, 1500, autosave), "Chunk is saved while saving is disabled");
        } finally {
            world.savingDisabled = false;
        }
        Preconditions.checkState(pump(server, 30_000, autosave), "Chunk isn't saved after enabling saving again");
        unload(world, chunk.getPos());
    }

    private static void reloadWhileSaving(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        int outdated = 0;
        final int rounds = 5;
        for (int i = 0; i < rounds; i++) {
            final ChunkPos pos = new ChunkPos(200 + i * 40, 200);
            final BlockPos blockPos = pos.getCenterAtY(100);

            final WorldChunk chunk = load(server, world, pos);
            world.setBlockState(blockPos, Blocks.GOLD_BLOCK.getDefaultState());
            unload(world, pos);
            Preconditions.checkState(pump(server, 60_000, () -> isUnloaded(world, chunk)), "Chunk doesn't unload");
            world.getChunkManager().threadedAnvilChunkStorage.completeAll();

            final WorldChunk chunk1 = load(server, world, pos);
            Preconditions.checkState(chunk1.getBlockState(blockPos).isOf(Blocks.GOLD_BLOCK), "Chunk isn't saved");
            world.setBlockState(blockPos, Blocks.DIAMOND_BLOCK.getDefaultState());

            final CountDownLatch latch = blockWorkers(); // delay serialization like it is under load
            unload(world, pos);
            Preconditions.checkState(pump(server, 5_000, () -> isUnloaded(world, chunk1)), "Chunk doesn't unload under load");
            world.getChunkManager().addTicket(TICKET, pos, 0, Unit.INSTANCE);
            ((IServerChunkManager) world.getChunkManager()).invokeTick();
            pump(server, 200, () -> false);
            latch.countDown();
            final WorldChunk chunk2 = load(server, world, pos);
            if (!chunk2.getBlockState(blockPos).isOf(Blocks.DIAMOND_BLOCK)) outdated++;
            unload(world, pos);
        }
        Preconditions.checkState(outdated == 0, "%s of %s chunks are rolled back after reloading", outdated, rounds);
    }

    /**
     * Places a chest with an item in it
     */
    private static BlockPos placeChest(ServerWorld world, ChunkPos pos, boolean failOffThread) {
        final BlockPos blockPos = pos.getCenterAtY(100);
        final BlockState state = Blocks.CHEST.getDefaultState();
        world.setBlockState(blockPos, state);
        final Thread serverThread = Thread.currentThread();
        final ChestBlockEntity chest = new ChestBlockEntity(blockPos, state) {
            @Override
            protected void writeNbt(NbtCompound nbt) {
                if (failOffThread && Thread.currentThread() != serverThread) throw new IllegalStateException("expected");
                super.writeNbt(nbt);
            }
        };
        world.addBlockEntity(chest);
        chest.setStack(0, new ItemStack(Items.DIAMOND, 42));
        return blockPos;
    }

    private static void assertChest(MinecraftServer server, ServerWorld world, ChunkPos pos, BlockPos blockPos) {
        final WorldChunk chunk = load(server, world, pos);
        final boolean isIntact = world.getBlockEntity(blockPos) instanceof ChestBlockEntity chest && chest.getStack(0).getCount() == 42;
        unload(world, pos);
        Preconditions.checkState(chunk.getBlockState(blockPos).isOf(Blocks.CHEST), "Chunk isn't saved");
        Preconditions.checkState(isIntact, "Contents of the chest are lost");
    }

    private static void pendingSavesAreLimited(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final ThreadedAnvilChunkStorage tacs = world.getChunkManager().threadedAnvilChunkStorage;
        final int limit = GlobalExecutors.GLOBAL_EXECUTOR_PARALLELISM * 64;
        final int size = 24;
        final List<WorldChunk> chunks = new ArrayList<>();
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) world.getChunkManager().addTicket(TICKET, new ChunkPos(600 + x, 600 + z), 0, Unit.INSTANCE);
        ((IServerChunkManager) world.getChunkManager()).invokeTick();
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) chunks.add(load(server, world, new ChunkPos(600 + x, 600 + z)));
        Preconditions.checkState(chunks.size() > limit, "Not enough chunks");
        for (WorldChunk chunk : chunks) chunk.setNeedsSaving(true);
        final Field field = java.util.Arrays.stream(ThreadedAnvilChunkStorage.class.getDeclaredFields()).filter(f -> f.getName().contains("pendingSerializations")).findFirst().orElseThrow();
        field.setAccessible(true);
        final AtomicInteger pending = (AtomicInteger) field.get(tacs);
        Preconditions.checkState(pump(server, 60_000, () -> pending.get() == 0), "Pending saves aren't counted correctly");
        final CountDownLatch latch = blockWorkers();
        try {
            for (WorldChunk chunk : chunks) world.getChunkManager().removeTicket(TICKET, chunk.getPos(), 0, Unit.INSTANCE);
            ((IServerChunkManager) world.getChunkManager()).invokeTick();
            Preconditions.checkState(pump(server, 30_000, () -> pending.get() >= limit), "Chunks aren't unloaded");
            Preconditions.checkState(!pump(server, 1_000, () -> pending.get() > limit), "%s chunks are being saved at once", pending.get());
        } finally {
            latch.countDown();
        }
        Preconditions.checkState(pump(server, 120_000, () -> chunks.stream().allMatch(chunk -> isUnloaded(world, chunk)) && pending.get() == 0), "Chunks aren't unloaded");
        for (WorldChunk chunk : chunks) {
            Preconditions.checkState(!chunk.needsSaving(), "%s isn't saved", chunk.getPos());
            Preconditions.checkState(tacs.getNbt(chunk.getPos()).get(30, TimeUnit.SECONDS).isPresent(), "%s isn't on disk", chunk.getPos());
        }
    }

    private static void blockEntitiesSurviveFailedSerialization(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final ChunkPos pos = new ChunkPos(300, 300);
        final WorldChunk chunk = load(server, world, pos);
        final BlockPos blockPos = placeChest(world, pos, true); // e.g. a modded block entity that isn't thread-safe
        unload(world, pos);
        Preconditions.checkState(pump(server, 60_000, () -> isUnloaded(world, chunk)), "Chunk doesn't unload");
        assertChest(server, world, pos, blockPos);
    }

    private static void blockEntitiesSurviveLateSavingFuture(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final ChunkPos pos = new ChunkPos(300, 340);
        final WorldChunk chunk = load(server, world, pos);
        final BlockPos blockPos = placeChest(world, pos, false);
        final ChunkHolder holder = getHolder(world, pos);
        Preconditions.checkState(pump(server, 60_000, () -> holder.getSavingFuture().isDone()), "Chunk is still busy");
        final CountDownLatch latch = blockWorkers();
        try {
            unload(world, pos);
            Preconditions.checkState(pump(server, 5_000, () -> isUnloaded(world, chunk)), "Chunk doesn't unload");
            // done by worldgen of neighbor chunks using an outdated list of holders
            combineSavingFuture(holder, CompletableFuture.completedFuture(null));
        } finally {
            latch.countDown();
        }
        assertChest(server, world, pos, blockPos);
    }

    private static void protoChunkIsSavedAfterLateSavingFuture(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final ThreadedAnvilChunkStorage tacs = world.getChunkManager().threadedAnvilChunkStorage;
        final ChunkPos pos = new ChunkPos(300, 460);
        // level of the ticket, not enough to generate the full chunk
        final int radius = -ChunkStatus.getDistanceFromFull(ChunkStatus.BIOMES);
        world.getChunkManager().addTicket(TICKET, pos, radius, Unit.INSTANCE);
        ((IServerChunkManager) world.getChunkManager()).invokeTick();
        final ChunkHolder holder = getHolder(world, pos);
        final CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> future = holder.getChunkAt(ChunkStatus.BIOMES, tacs);
        Preconditions.checkState(pump(server, 60_000, () -> future.isDone() && holder.getSavingFuture().isDone()), "Chunk doesn't generate");
        final Chunk chunk = future.join().left().orElseThrow();
        chunk.setNeedsSaving(true);
        final CountDownLatch latch = blockWorkers();
        try {
            world.getChunkManager().removeTicket(TICKET, pos, radius, Unit.INSTANCE);
            Preconditions.checkState(pump(server, 5_000, () -> getHolder(world, pos) == null && !chunk.needsSaving()), "Chunk doesn't unload");
            combineSavingFuture(holder, CompletableFuture.completedFuture(null));
        } finally {
            latch.countDown();
        }
        tacs.completeAll();
        final NbtCompound saved = tacs.getNbt(pos).get(30, TimeUnit.SECONDS).orElse(null);
        Preconditions.checkState(saved != null && saved.getString("Status").contains("biomes"), "Partially generated chunk isn't saved: %s", saved == null ? null : saved.getString("Status"));
    }

    /**
     * Worldgen of a neighbor chunk is still modifying the chunk when it is unloaded and loaded again
     */
    private static void protoChunkReloadWaitsForSave(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final ThreadedAnvilChunkStorage tacs = world.getChunkManager().threadedAnvilChunkStorage;
        final int radius = -ChunkStatus.getDistanceFromFull(ChunkStatus.BIOMES);
        for (boolean neighborFinishes : new boolean[]{true, false}) {
            final ChunkPos pos = new ChunkPos(300, neighborFinishes ? 700 : 740);
            world.getChunkManager().addTicket(TICKET, pos, radius, Unit.INSTANCE);
            ((IServerChunkManager) world.getChunkManager()).invokeTick();
            final ChunkHolder holder = getHolder(world, pos);
            final CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> future = holder.getChunkAt(ChunkStatus.BIOMES, tacs);
            Preconditions.checkState(pump(server, 60_000, () -> future.isDone() && holder.getSavingFuture().isDone()), "Chunk doesn't generate");
            final Chunk chunk = future.join().left().orElseThrow();
            chunk.setNeedsSaving(true);
            final CompletableFuture<Void> neighbor = new CompletableFuture<>();
            final CountDownLatch latch = blockWorkers();
            try {
                world.getChunkManager().removeTicket(TICKET, pos, radius, Unit.INSTANCE);
                Preconditions.checkState(pump(server, 5_000, () -> getHolder(world, pos) == null && !chunk.needsSaving()), "Chunk doesn't unload");
                combineSavingFuture(holder, neighbor);
            } finally {
                latch.countDown();
            }
            world.getChunkManager().addTicket(TICKET, pos, radius, Unit.INSTANCE);
            ((IServerChunkManager) world.getChunkManager()).invokeTick();
            final CompletableFuture<Either<Chunk, ChunkHolder.Unloaded>> reloaded = getHolder(world, pos).getChunkAt(ChunkStatus.BIOMES, tacs);
            pump(server, 500, () -> false);
            final BlockPos blockPos = pos.getCenterAtY(100);
            chunk.setBlockState(blockPos, Blocks.GOLD_BLOCK.getDefaultState(), false);
            if (neighborFinishes) neighbor.complete(null);
            Preconditions.checkState(pump(server, 30_000, reloaded::isDone), "Chunk can't be loaded again");
            final Chunk current = reloaded.join().left().orElseThrow();
            Preconditions.checkState(current != chunk && current.getBlockState(blockPos).isOf(Blocks.GOLD_BLOCK), "Outdated chunk is loaded");
            neighbor.complete(null);
            world.getChunkManager().removeTicket(TICKET, pos, radius, Unit.INSTANCE);
        }
    }

    private static void borderChunkUpdatesAreFlushed(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final WorldChunk chunk = load(server, world, new ChunkPos(300, 500));
        final ChunkHolder holder = getHolder(world, chunk.getPos());
        Preconditions.checkState(holder.getLevelType() == ChunkHolder.LevelType.BORDER, "Not a border chunk");
        final Field pendingBlockUpdates = ChunkHolder.class.getDeclaredField("pendingBlockUpdates");
        pendingBlockUpdates.setAccessible(true);
        world.setBlockState(chunk.getPos().getCenterAtY(100), Blocks.GOLD_BLOCK.getDefaultState());
        Preconditions.checkState(pendingBlockUpdates.getBoolean(holder), "Block update isn't recorded");
        world.getChunkManager().tick(() -> true, true);
        final boolean isPending = pendingBlockUpdates.getBoolean(holder);
        unload(world, chunk.getPos());
        Preconditions.checkState(!isPending, "Block update isn't sent to players");
    }

    private static void pendingWriteIsNotModifiedByLoading(MinecraftServer server) throws Exception {
        final ServerWorld world = server.getOverworld();
        final ThreadedAnvilChunkStorage tacs = world.getChunkManager().threadedAnvilChunkStorage;
        final ChunkPos pos = new ChunkPos(300, 380);
        final NbtCompound written = new NbtCompound();
        written.putInt("DataVersion", net.minecraft.SharedConstants.getGameVersion().getWorldVersion());
        written.putString("Status", "full");
        final Thread[] modifiedBy = new Thread[1];
        final NbtCompound observed = new NbtCompound() {
            @Override
            public NbtElement put(String key, NbtElement element) {
                modifiedBy[0] = Thread.currentThread();
                return super.put(key, element);
            }
        };
        observed.copyFrom(written);
        modifiedBy[0] = null;
        final Method method = ThreadedAnvilChunkStorage.class.getDeclaredMethod("getUpdatedChunkNbt", ChunkPos.class);
        method.setAccessible(true);
        final CountDownLatch latch = blockWorkers(); // keeps the write pending
        try {
            tacs.setNbt(pos, observed);
            final CompletableFuture<?> future = (CompletableFuture<?>) method.invoke(tacs, pos);
            Preconditions.checkState(pump(server, 30_000, future::isDone), "Chunk data can't be read");
        } finally {
            latch.countDown();
            tacs.setNbt(pos, null);
        }
        Preconditions.checkState(modifiedBy[0] == null, "Data that is being written is modified by %s", modifiedBy[0]);
    }

    private static void cancelledChunkLoadInProgress(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        for (int i = 0; i < 10; i++) {
            final ChunkPos pos = new ChunkPos(400 + i * 40, 400);
            final CountDownLatch latch = blockWorkers();
            try {
                world.getChunkManager().addTicket(TICKET, pos, 0, Unit.INSTANCE);
                ((IServerChunkManager) world.getChunkManager()).invokeTick();
                unload(world, pos);
                world.getChunkManager().addTicket(TICKET, pos, 0, Unit.INSTANCE);
                ((IServerChunkManager) world.getChunkManager()).invokeTick();
            } finally {
                latch.countDown();
            }
            load(server, world, pos);
            unload(world, pos);
        }
    }

    private static void cancelledChunkLoads(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final java.util.Random random = new java.util.Random(0);
        final List<ChunkPos> positions = new ArrayList<>();
        for (int x = 0; x < 6; x++)
            for (int z = 0; z < 6; z++)
                positions.add(new ChunkPos(-200 + x * 3, -200 + z * 3));
        for (int round = 0; round < 60; round++) {
            for (ChunkPos pos : positions) world.getChunkManager().addTicket(TICKET, pos, 0, Unit.INSTANCE);
            ((IServerChunkManager) world.getChunkManager()).invokeTick();
            pump(server, random.nextInt(30), () -> false);
            for (ChunkPos pos : positions) world.getChunkManager().removeTicket(TICKET, pos, 0, Unit.INSTANCE);
            ((IServerChunkManager) world.getChunkManager()).invokeTick();
            pump(server, random.nextInt(5), () -> false);
        }
        for (ChunkPos pos : positions) load(server, world, pos);
        for (ChunkPos pos : positions) unload(world, pos);
    }

    private static void flushWithPendingEntityChunks(MinecraftServer server) {
        final ServerWorld world = server.getOverworld();
        final ThreadedAnvilChunkStorage tacs = world.getChunkManager().threadedAnvilChunkStorage;
        final List<ChunkPos> positions = new ArrayList<>();
        for (int x = 0; x < 40; x++)
            for (int z = 0; z < 40; z++)
                positions.add(new ChunkPos(1000 + x, 1000 + z));
        for (ChunkPos pos : positions) {
            invokeStatusChange(tacs, pos, ChunkHolder.LevelType.BORDER);
            final Entity entity = EntityType.ARMOR_STAND.create(world); // chunks without entities aren't flushed
            entity.setPosition(pos.getStartX() + 8, 200, pos.getStartZ() + 8);
            world.spawnEntity(entity);
        }
        world.save(null, true, false); // never returns if entity chunks can't finish loading
        for (ChunkPos pos : positions) invokeStatusChange(tacs, pos, ChunkHolder.LevelType.INACCESSIBLE);
        world.save(null, true, false);

        // the entities are on disk now, make them arrive while flushing
        final CountDownLatch latch = blockWorkers();
        for (ChunkPos pos : positions) invokeStatusChange(tacs, pos, ChunkHolder.LevelType.BORDER);
        for (ChunkPos pos : positions) {
            final Entity entity = EntityType.ARMOR_STAND.create(world);
            entity.setPosition(pos.getStartX() + 8, 210, pos.getStartZ() + 8);
            world.spawnEntity(entity);
        }
        CompletableFuture.delayedExecutor(2, TimeUnit.SECONDS).execute(latch::countDown);
        world.save(null, true, false);
        for (ChunkPos pos : positions) {
            final Box box = new Box(pos.getStartX(), 190, pos.getStartZ(), pos.getStartX() + 16, 220, pos.getStartZ() + 16);
            Preconditions.checkState(world.getEntitiesByClass(ArmorStandEntity.class, box, entity -> true).size() == 2, "Entities of %s are lost", pos);
            invokeStatusChange(tacs, pos, ChunkHolder.LevelType.INACCESSIBLE);
        }
    }

    private static void invokeStatusChange(ThreadedAnvilChunkStorage tacs, ChunkPos pos, ChunkHolder.LevelType levelType) {
        try {
            final Method method = ThreadedAnvilChunkStorage.class.getDeclaredMethod("onChunkStatusChange", ChunkPos.class, ChunkHolder.LevelType.class);
            method.setAccessible(true);
            method.invoke(tacs, pos, levelType);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

}
