package com.ishland.c2me.notickvd.mixin;

import net.minecraft.block.Block;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(WorldChunk.class)
public class MixinWorldChunk {

    /**
     * Vanilla sends the chunk after post-processing, but players have already received it here
     */
    @ModifyArg(method = "runPostProcessing", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;I)Z"))
    private int notifyListenersWhenPostProcessing(int flags) {
        return (flags & ~Block.NO_REDRAW) | Block.NOTIFY_LISTENERS;
    }

}
