package com.ishland.c2me.threading.worldgen.mixin.cancellation;

import net.minecraft.server.world.ThreadedAnvilChunkStorage;
import net.minecraft.world.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ThreadedAnvilChunkStorage.class)
public class MixinThreadedAnvilChunkStorage {

    /**
     * The ticket is only needed to keep the chunk and its neighbors loaded, using a lower level allows them to be cancelled
     */
    @Redirect(method = "getChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/ChunkStatus;getDistanceFromFull(Lnet/minecraft/world/chunk/ChunkStatus;)I"))
    private int modifyAddedLightTicketDistance(ChunkStatus status) {
        return c2me$getLightTicketDistance(status);
    }

    @Dynamic
    @Redirect(method = "method_20443", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/ChunkStatus;getDistanceFromFull(Lnet/minecraft/world/chunk/ChunkStatus;)I")) // lambda expression in releaseLightTicket
    private int modifyRemovedLightTicketDistance(ChunkStatus status) {
        return c2me$getLightTicketDistance(status);
    }

    @Unique
    private static int c2me$getLightTicketDistance(ChunkStatus status) {
        return status == ChunkStatus.LIGHT ? ChunkStatus.getDistanceFromFull(ChunkStatus.STRUCTURE_STARTS) - 2 : ChunkStatus.getDistanceFromFull(status);
    }

}
