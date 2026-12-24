package com.ishland.c2me.opts.worldgen.vanilla.mixin.tlcache;

import it.unimi.dsi.fastutil.objects.Object2BooleanLinkedOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.util.function.BooleanBiFunction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

/**
 * Lower priority than the default one as lithium (mixin.shapes.blockstate_cache) replaces the same method with an equivalent
 */
@Mixin(value = Block.class, priority = 900)
public class MixinBlock {

    @Unique
    private static final ThreadLocal<Object2BooleanLinkedOpenHashMap<VoxelShape>> c2me$fullCubeShapeCache =
            ThreadLocal.withInitial(() -> new Object2BooleanLinkedOpenHashMap<>(256, 0.25F) {
                @Override
                protected void rehash(int newN) {
                    if (newN > n) {
                        super.rehash(newN);
                    }
                }
            });

    /**
     * @author ishland
     * @reason use ThreadLocal cache
     */
    @Overwrite
    public static boolean isShapeFullCube(VoxelShape shape) {
        final Object2BooleanLinkedOpenHashMap<VoxelShape> cache = c2me$fullCubeShapeCache.get();
        if (cache.containsKey(shape)) {
            return cache.getAndMoveToFirst(shape);
        }
        final boolean result = !VoxelShapes.matchesAnywhere(VoxelShapes.fullCube(), shape, BooleanBiFunction.NOT_SAME);
        if (cache.size() >= 256) {
            cache.removeLastBoolean();
        }
        cache.putAndMoveToFirst(shape, result);
        return result;
    }

}
