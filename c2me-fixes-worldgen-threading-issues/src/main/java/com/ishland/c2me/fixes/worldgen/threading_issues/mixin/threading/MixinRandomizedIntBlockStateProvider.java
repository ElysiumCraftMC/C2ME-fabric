package com.ishland.c2me.fixes.worldgen.threading_issues.mixin.threading;

import net.minecraft.block.BlockState;
import net.minecraft.state.property.IntProperty;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.intprovider.IntProvider;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.gen.stateprovider.BlockStateProvider;
import net.minecraft.world.gen.stateprovider.RandomizedIntBlockStateProvider;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(RandomizedIntBlockStateProvider.class)
public abstract class MixinRandomizedIntBlockStateProvider {

    @Shadow @Nullable private IntProperty property;

    @Shadow @Final private BlockStateProvider source;

    @Shadow @Final private String propertyName;

    @Shadow @Final private IntProvider values;

    @Shadow
    private static IntProperty getIntPropertyByName(BlockState state, String propertyName) {
        throw new AbstractMethodError();
    }

    /**
     * @author ishland
     * @reason the property can be replaced by another thread between checking and using it
     */
    @Overwrite
    public BlockState getBlockState(Random random, BlockPos pos) {
        // TODO [VanillaCopy]
        final BlockState blockState = this.source.getBlockState(random, pos);
        IntProperty property = this.property; // used as cache only
        if (property == null || !blockState.contains(property)) {
            property = getIntPropertyByName(blockState, this.propertyName);
            this.property = property;
        }

        return blockState.with(property, this.values.get(random));
    }

}
