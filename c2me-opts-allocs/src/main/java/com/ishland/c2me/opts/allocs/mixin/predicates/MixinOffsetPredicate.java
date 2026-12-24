package com.ishland.c2me.opts.allocs.mixin.predicates;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3i;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.gen.blockpredicate.OffsetPredicate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(OffsetPredicate.class)
public abstract class MixinOffsetPredicate {

    @Shadow protected abstract boolean test(BlockState state);

    @Shadow @Final protected Vec3i offset;

    /**
     * @author ishland
     * @reason reduce allocs
     */
    @Overwrite
    public final boolean test(StructureWorldAccess structureWorldAccess, BlockPos blockPos) {
        if (blockPos instanceof BlockPos.Mutable mutable) {
            final int x = mutable.getX();
            final int y = mutable.getY();
            final int z = mutable.getZ();
            final BlockState state = structureWorldAccess.getBlockState(mutable.set(x + this.offset.getX(), y + this.offset.getY(), z + this.offset.getZ()));
            mutable.set(x, y, z);
            return this.test(state);
        } else {
            return this.test(structureWorldAccess.getBlockState(blockPos.add(this.offset)));
        }
    }

}
