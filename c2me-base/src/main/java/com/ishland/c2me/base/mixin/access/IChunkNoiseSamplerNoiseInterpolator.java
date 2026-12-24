package com.ishland.c2me.base.mixin.access;

import net.minecraft.world.gen.chunk.ChunkNoiseSampler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChunkNoiseSampler.NoiseInterpolator.class)
public interface IChunkNoiseSamplerNoiseInterpolator {

    @Invoker
    void invokeSampleNoiseX(double deltaX);

    @Invoker
    void invokeSampleNoiseY(double deltaY);

    @Invoker
    void invokeSampleNoiseZ(double deltaZ);

}
