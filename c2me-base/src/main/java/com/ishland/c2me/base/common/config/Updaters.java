package com.ishland.c2me.base.common.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedList;
import java.util.Queue;
import java.util.function.Consumer;

public class Updaters {

    static final Logger LOGGER = LoggerFactory.getLogger("C2ME Config Updater");
    private static final Long2ObjectOpenHashMap<Consumer<Config>> updaters = new Long2ObjectOpenHashMap<>();

    static {
        updaters.put(0, source -> {
            Queue<Runnable> pendingActions = new LinkedList<>();
            Queue<Config> pendingConfigs = new LinkedList<>();
            pendingConfigs.add(source);
            while (!pendingConfigs.isEmpty()) {
                final Config config = pendingConfigs.poll();
                for (Config.Entry entry : config.entrySet()) {
                    if (entry.getValue() instanceof Config) pendingConfigs.add(entry.getValue());
                    else pendingActions.add(() -> entry.setValue("default"));
                }
            }
            pendingActions.forEach(Runnable::run);
        });
        updaters.put(1, source -> {
            final Object _ioSystem = source.get("asyncIO");
            if (_ioSystem instanceof CommentedConfig ioSystem) {
                // rename asyncIO to ioSystem
                source.remove("asyncIO");
                source.add("ioSystem", ioSystem);

                final Object _async = ioSystem.get("enabled");
                if (_async instanceof Boolean async) {
                    // rename enabled to async
                    ioSystem.remove("enabled");
                    ioSystem.add("async", async);
                }
            }
        });
        updaters.put(2, source -> {
            final Object _generalOptimizations = source.get("generalOptimizations");
            final Object _ioSystem = source.get("ioSystem");
            if (_generalOptimizations instanceof CommentedConfig generalOptimizations &&
                    _ioSystem instanceof CommentedConfig ioSystem) {
                final Object _chunkStreamVersion = generalOptimizations.get("chunkStreamVersion");
                if (_chunkStreamVersion instanceof Number chunkStreamVersion) {
                    // move to ioSystem
                    generalOptimizations.remove("chunkStreamVersion");
                    ioSystem.add("chunkStreamVersion", chunkStreamVersion);
                }
            }
        });
    }

    public static void update(Config config) {
        while (true) {
            final long version = config.getLongOrElse("version", 0);
            final Consumer<Config> updater = updaters.get(version);
            if (updater != null) {
                LOGGER.info("Updating config from {} to {}", version, version + 1);
                updater.accept(config);
                config.set("version", version + 1);
            } else {
                break;
            }
        }
        migrateRenamedOptions(config);
    }

    /**
     * Not using the config version here as newer minecraft versions reset the config if the version is higher than theirs
     */
    private static void migrateRenamedOptions(Config config) {
        final Object asyncScheduling = config.get("asyncScheduling.enabled");
        if (asyncScheduling instanceof Boolean && !config.contains("threadedWorldGen.asyncScheduling")) {
            config.set("threadedWorldGen.asyncScheduling", asyncScheduling);
        }
        final Object doMidTickChunkTasks = config.get("generalOptimizations.doMidTickChunkTasks");
        if (doMidTickChunkTasks == Boolean.FALSE && !config.contains("generalOptimizations.midTickChunkTasksInterval")) {
            config.set("generalOptimizations.midTickChunkTasksInterval", -1);
        }
    }

}
