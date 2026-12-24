package com.ishland.c2me.opts.worldgen.vanilla.mixin.structure_weight_sampler;

import com.google.common.collect.Iterators;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import net.minecraft.structure.JigsawJunction;
import net.minecraft.util.math.BlockBox;
import net.minecraft.world.gen.StructureWeightSampler;
import net.minecraft.world.gen.densityfunction.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(StructureWeightSampler.class)
public abstract class MixinStructureWeightSampler {

    @Shadow @Final private ObjectListIterator<StructureWeightSampler.class_7301> pieceIterator;

    @Shadow @Final private ObjectListIterator<JigsawJunction> junctionIterator;

    @Shadow
    private static double getStructureWeight(int x, int y, int z, int i) {
        throw new AbstractMethodError();
    }

    @Unique
    private StructureWeightSampler.class_7301[] c2me$pieceArray;

    @Unique
    private JigsawJunction[] c2me$junctionArray;

    @Unique
    private void c2me$initArrays() {
        this.c2me$pieceArray = Iterators.toArray(this.pieceIterator, StructureWeightSampler.class_7301.class);
        this.pieceIterator.back(Integer.MAX_VALUE);
        this.c2me$junctionArray = Iterators.toArray(this.junctionIterator, JigsawJunction.class);
        this.junctionIterator.back(Integer.MAX_VALUE);
    }

    /**
     * @author ishland
     * @reason optimize impl
     */
    @Overwrite
    public double sample(DensityFunction.NoisePos pos) {
        if (this.c2me$pieceArray == null || this.c2me$junctionArray == null) {
            this.c2me$initArrays();
        }

        final int blockX = pos.blockX();
        final int blockY = pos.blockY();
        final int blockZ = pos.blockZ();
        double weight = 0.0;

        for (StructureWeightSampler.class_7301 piece : this.c2me$pieceArray) {
            final BlockBox blockBox = piece.box();
            final int x = Math.max(0, Math.max(blockBox.getMinX() - blockX, blockX - blockBox.getMaxX()));
            final int z = Math.max(0, Math.max(blockBox.getMinZ() - blockZ, blockZ - blockBox.getMaxZ()));
            final int groundY = blockBox.getMinY() + piece.groundLevelDelta();
            final int y = blockY - groundY;

            weight += switch (piece.terrainAdjustment()) {
                case NONE -> 0.0;
                case BURY -> getMagnitudeWeight(x, y, z);
                case BEARD_THIN -> getStructureWeight(x, y, z, y) * 0.8;
                case BEARD_BOX -> getStructureWeight(x, Math.max(0, Math.max(groundY - blockY, blockY - blockBox.getMaxY())), z, y) * 0.8;
            };
        }

        for (JigsawJunction junction : this.c2me$junctionArray) {
            final int y = blockY - junction.getSourceGroundY();
            weight += getStructureWeight(blockX - junction.getSourceX(), y, blockZ - junction.getSourceZ(), y) * 0.4;
        }

        return weight;
    }

    /**
     * @author ishland
     * @reason optimize impl
     */
    @Overwrite
    private static double getMagnitudeWeight(int x, int y, int z) {
        final double halfY = (double) y / 2.0;
        final double d = Math.sqrt((double) x * (double) x + halfY * halfY + (double) z * (double) z);
        return d > 6.0 ? 0.0 : 1.0 - d / 6.0;
    }

}
