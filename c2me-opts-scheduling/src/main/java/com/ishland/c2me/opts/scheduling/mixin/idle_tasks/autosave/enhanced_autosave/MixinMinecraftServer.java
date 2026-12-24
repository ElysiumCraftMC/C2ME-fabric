package com.ishland.c2me.opts.scheduling.mixin.idle_tasks.autosave.enhanced_autosave;

import com.ishland.c2me.opts.scheduling.common.idle_tasks.IThreadedAnvilChunkStorage;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTask;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Util;
import net.minecraft.util.thread.ReentrantThreadExecutor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer extends ReentrantThreadExecutor<ServerTask> {

    @Shadow public abstract Iterable<ServerWorld> getWorlds();

    @Shadow private long timeReference;

    @Shadow private boolean waitingForNextTick;

    @Shadow private long nextTickTimestamp;

    public MixinMinecraftServer(String string) {
        super(string);
    }

    @Unique
    private boolean c2me$shouldKeepSavingChunks() {
        // vanilla shouldKeepTicking(), but reserving 1ms as saving a chunk takes a while
        return this.hasRunningTasks() || Util.getMeasuringTimeMs() < (this.waitingForNextTick ? this.nextTickTimestamp : this.timeReference) - 1L;
    }

    @Inject(method = "runOneTask", at = @At("RETURN"), cancellable = true)
    private void saveChunksWhenIdle(CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() || !this.c2me$shouldKeepSavingChunks()) return;
        for (ServerWorld serverWorld : this.getWorlds()) {
            if (((IThreadedAnvilChunkStorage) serverWorld.getChunkManager().threadedAnvilChunkStorage).c2me$runOneChunkAutoSave()) {
                cir.setReturnValue(true);
                return;
            }
        }
    }

}
