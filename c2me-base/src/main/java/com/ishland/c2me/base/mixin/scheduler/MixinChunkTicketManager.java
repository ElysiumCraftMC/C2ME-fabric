package com.ishland.c2me.base.mixin.scheduler;

import com.ishland.c2me.base.common.scheduler.IVanillaChunkManager;
import net.minecraft.server.world.ChunkTicketManager;
import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkTicketManager.class)
public class MixinChunkTicketManager {

    @Inject(method = "tick", at = @At("HEAD"))
    private void startConsolidatingLevelUpdates(ThreadedAnvilChunkStorage chunkStorage, CallbackInfoReturnable<Boolean> cir) {
        ((IVanillaChunkManager) chunkStorage).c2me$getSchedulingManager().setConsolidatingLevelUpdates(true);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void submitLevelUpdates(ThreadedAnvilChunkStorage chunkStorage, CallbackInfoReturnable<Boolean> cir) {
        ((IVanillaChunkManager) chunkStorage).c2me$getSchedulingManager().setConsolidatingLevelUpdates(false);
    }

}
