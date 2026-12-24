package com.ishland.c2me.opts.math.mixin;

import com.ishland.c2me.base.mixin.access.IChunkNoiseSamplerNoiseInterpolator;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.world.gen.chunk.ChunkNoiseSampler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Consumer;

@Mixin(ChunkNoiseSampler.class)
public class MixinChunkNoiseSampler {

    @Mutable
    @Shadow @Final private List<ChunkNoiseSampler.NoiseInterpolator> interpolators;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void postInit(CallbackInfo ci) {
        this.interpolators = new ObjectArrayList<>(this.interpolators);
    }

    @Redirect(method = "sampleNoiseX", at = @At(value = "INVOKE", target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V"))
    private void replaceIterationX(List<ChunkNoiseSampler.NoiseInterpolator> instance, Consumer<ChunkNoiseSampler.NoiseInterpolator> consumer, int blockX, double deltaX) {
        if (instance == this.interpolators && instance instanceof ObjectArrayList<ChunkNoiseSampler.NoiseInterpolator> list) {
            final int size = list.size();
            final Object[] elements = list.elements();
            for (int i = 0; i < size; i++) {
                ((IChunkNoiseSamplerNoiseInterpolator) elements[i]).invokeSampleNoiseX(deltaX);
            }
        } else {
            instance.forEach(consumer);
        }
    }

    @Redirect(method = "sampleNoiseY", at = @At(value = "INVOKE", target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V"))
    private void replaceIterationY(List<ChunkNoiseSampler.NoiseInterpolator> instance, Consumer<ChunkNoiseSampler.NoiseInterpolator> consumer, int blockY, double deltaY) {
        if (instance == this.interpolators && instance instanceof ObjectArrayList<ChunkNoiseSampler.NoiseInterpolator> list) {
            final int size = list.size();
            final Object[] elements = list.elements();
            for (int i = 0; i < size; i++) {
                ((IChunkNoiseSamplerNoiseInterpolator) elements[i]).invokeSampleNoiseY(deltaY);
            }
        } else {
            instance.forEach(consumer);
        }
    }

    @Redirect(method = "sampleNoiseZ", at = @At(value = "INVOKE", target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V"))
    private void replaceIterationZ(List<ChunkNoiseSampler.NoiseInterpolator> instance, Consumer<ChunkNoiseSampler.NoiseInterpolator> consumer, int blockZ, double deltaZ) {
        if (instance == this.interpolators && instance instanceof ObjectArrayList<ChunkNoiseSampler.NoiseInterpolator> list) {
            final int size = list.size();
            final Object[] elements = list.elements();
            for (int i = 0; i < size; i++) {
                ((IChunkNoiseSamplerNoiseInterpolator) elements[i]).invokeSampleNoiseZ(deltaZ);
            }
        } else {
            instance.forEach(consumer);
        }
    }

}
