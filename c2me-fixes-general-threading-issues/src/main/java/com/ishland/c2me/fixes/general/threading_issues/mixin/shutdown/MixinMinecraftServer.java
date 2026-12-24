package com.ishland.c2me.fixes.general.threading_issues.mixin.shutdown;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTask;
import net.minecraft.util.thread.ReentrantThreadExecutor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer extends ReentrantThreadExecutor<ServerTask> {

    @Unique
    private volatile boolean c2me$startedFinalSave = false;

    public MixinMinecraftServer(String string) {
        super(string);
    }

    /**
     * Vanilla runs tasks on the calling thread as soon as the server begins to shut down,
     * while chunks are still being unloaded on the server thread
     */
    @Redirect(method = "shouldExecuteAsync", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;isStopped()Z"))
    private boolean keepQueueingTasksUntilFinalSave(MinecraftServer instance) {
        return instance.isStopped() && this.c2me$startedFinalSave;
    }

    @Inject(method = "shutdown", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;save(ZZZ)Z"))
    private void onFinalSave(CallbackInfo ci) {
        this.c2me$stopQueueingTasks();
    }

    /**
     * shutdown() doesn't reach the final save if an error occurs, and queued tasks would never complete
     */
    @Inject(method = "runServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;exit()V"))
    private void onExit(CallbackInfo ci) {
        this.c2me$stopQueueingTasks();
    }

    @Unique
    private void c2me$stopQueueingTasks() {
        this.c2me$startedFinalSave = true;
        this.runTasks(() -> this.getTaskCount() == 0); // nothing runs queued tasks after this
    }

}
