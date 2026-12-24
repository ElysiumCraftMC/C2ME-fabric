package com.ishland.c2me.opts.worldgen.vanilla.mixin.aquifer;

import com.ishland.c2me.opts.worldgen.general.common.random_instances.RandomUtils;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.math.random.RandomSplitter;
import net.minecraft.world.biome.source.util.VanillaBiomeParameters;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.gen.chunk.AquiferSampler;
import net.minecraft.world.gen.densityfunction.DensityFunction;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AquiferSampler.Impl.class)
public abstract class MixinAquiferSamplerImpl {

    @Shadow
    @Final
    private int startX;

    @Shadow
    @Final
    private int startY;

    @Shadow
    @Final
    private int startZ;

    @Shadow
    @Final
    private int sizeZ;

    @Shadow
    @Final
    private int sizeX;

    @Shadow
    @Final
    private long[] blockPositions;

    @Shadow
    @Final
    private RandomSplitter randomDeriver;

    @Shadow
    @Final
    private AquiferSampler.FluidLevel[] waterLevels;

    @Shadow
    @Final
    private DensityFunction barrierNoise;

    @Shadow
    @Final
    private DensityFunction fluidLevelFloodednessNoise;

    @Shadow
    @Final
    private DensityFunction fluidTypeNoise;

    @Shadow
    @Final
    private DensityFunction erosionDensityFunction;

    @Shadow
    @Final
    private DensityFunction depthDensityFunction;

    @Shadow
    @Final
    private static double NEEDS_FLUID_TICK_DISTANCE_THRESHOLD;

    @Shadow
    private boolean needsFluidTick;

    @Shadow
    @Final
    private AquiferSampler.FluidLevelSampler fluidLevelSampler;

    @Shadow
    protected abstract int index(int x, int y, int z);

    @Shadow
    private static double maxDistance(int i, int a) {
        throw new AbstractMethodError();
    }

    @Shadow
    protected abstract int getNoiseBasedFluidLevel(int blockX, int blockY, int blockZ, int surfaceHeightEstimate);

    @Shadow
    protected abstract AquiferSampler.FluidLevel getFluidLevel(int blockX, int blockY, int blockZ);

    @Unique
    private int c2me$dist1;
    @Unique
    private int c2me$dist2;
    @Unique
    private int c2me$dist3;
    @Unique
    private long c2me$pos1;
    @Unique
    private long c2me$pos2;
    @Unique
    private long c2me$pos3;

    /**
     * Lazily sampled barrier noise of the current block, NaN if not sampled yet
     */
    @Unique
    private double c2me$barrier;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onInit(CallbackInfo info) {
        final int sizeY = this.blockPositions.length / (this.sizeX * this.sizeZ);
        final Random random = RandomUtils.getRandom(this.randomDeriver);
        int index = 0;
        for (int y = this.startY; y < this.startY + sizeY; y++) {
            for (int z = this.startZ; z < this.startZ + this.sizeZ; z++) {
                for (int x = this.startX; x < this.startX + this.sizeX; x++) {
                    RandomUtils.derive(this.randomDeriver, random, x, y, z);
                    final int blockX = x * 16 + random.nextInt(10);
                    final int blockY = y * 12 + random.nextInt(9);
                    final int blockZ = z * 16 + random.nextInt(10);
                    this.blockPositions[index++] = BlockPos.asLong(blockX, blockY, blockZ);
                }
            }
        }
    }

    /**
     * @author ishland
     * @reason make C2 happier by splitting method into many
     */
    @Overwrite
    @Nullable
    public BlockState apply(DensityFunction.NoisePos pos, double density) {
        if (density > 0.0) {
            this.needsFluidTick = false;
            return null;
        }
        final int x = pos.blockX();
        final int y = pos.blockY();
        final int z = pos.blockZ();
        if (this.fluidLevelSampler.getFluidLevel(x, y, z).getBlockState(y).isOf(Blocks.LAVA)) {
            this.needsFluidTick = false;
            return Blocks.LAVA.getDefaultState();
        }
        this.c2me$refreshNearestPositions(x, y, z);
        return this.c2me$applyNearest(pos, density, x, y, z);
    }

    @Unique
    private BlockState c2me$applyNearest(DensityFunction.NoisePos pos, double density, int x, int y, int z) {
        final AquiferSampler.FluidLevel fluidLevel1 = this.getWaterLevel(this.c2me$pos1);
        final double distance12 = maxDistance(this.c2me$dist1, this.c2me$dist2);
        final BlockState blockState = fluidLevel1.getBlockState(y);
        if (distance12 <= 0.0) {
            this.needsFluidTick = distance12 >= NEEDS_FLUID_TICK_DISTANCE_THRESHOLD;
            return blockState;
        }
        if (blockState.isOf(Blocks.WATER) && this.fluidLevelSampler.getFluidLevel(x, y - 1, z).getBlockState(y - 1).isOf(Blocks.LAVA)) {
            this.needsFluidTick = true;
            return blockState;
        }
        this.c2me$barrier = Double.NaN;
        final AquiferSampler.FluidLevel fluidLevel2 = this.getWaterLevel(this.c2me$pos2);
        if (density + distance12 * this.c2me$calculateDensity(pos, fluidLevel1, fluidLevel2) > 0.0) {
            this.needsFluidTick = false;
            return null;
        }
        return this.c2me$applyThirdNearest(pos, density, distance12, fluidLevel1, fluidLevel2, blockState);
    }

    @Unique
    private BlockState c2me$applyThirdNearest(DensityFunction.NoisePos pos, double density, double distance12, AquiferSampler.FluidLevel fluidLevel1, AquiferSampler.FluidLevel fluidLevel2, BlockState blockState) {
        final AquiferSampler.FluidLevel fluidLevel3 = this.getWaterLevel(this.c2me$pos3);
        if (this.c2me$isBarrier(pos, density, distance12, maxDistance(this.c2me$dist1, this.c2me$dist3), fluidLevel1, fluidLevel3)
                || this.c2me$isBarrier(pos, density, distance12, maxDistance(this.c2me$dist2, this.c2me$dist3), fluidLevel2, fluidLevel3)) {
            this.needsFluidTick = false;
            return null;
        }
        this.needsFluidTick = true;
        return blockState;
    }

    @Unique
    private boolean c2me$isBarrier(DensityFunction.NoisePos pos, double density, double distance12, double distance, AquiferSampler.FluidLevel fluidLevel1, AquiferSampler.FluidLevel fluidLevel2) {
        return distance > 0.0 && density + distance12 * distance * this.c2me$calculateDensity(pos, fluidLevel1, fluidLevel2) > 0.0;
    }

    /**
     * The iteration order must match vanilla, as it decides which position wins if there are multiple ones with the same distance
     */
    @Unique
    private void c2me$refreshNearestPositions(int x, int y, int z) {
        final int startIndex = this.index((x - 5) >> 4, Math.floorDiv(y + 1, 12) - 1, (z - 5) >> 4);
        final int strideZ = this.sizeX;
        final int strideY = this.sizeX * this.sizeZ;
        int dist1 = Integer.MAX_VALUE;
        int dist2 = Integer.MAX_VALUE;
        int dist3 = Integer.MAX_VALUE;
        long pos1 = 0;
        long pos2 = 0;
        long pos3 = 0;

        for (int offX = 0; offX <= 1; ++offX) {
            for (int offY = 0; offY <= 2; ++offY) {
                for (int offZ = 0; offZ <= 1; ++offZ) {
                    final long position = this.blockPositions[startIndex + offX + offY * strideY + offZ * strideZ];

                    final int dx = BlockPos.unpackLongX(position) - x;
                    final int dy = BlockPos.unpackLongY(position) - y;
                    final int dz = BlockPos.unpackLongZ(position) - z;
                    final int dist = dx * dx + dy * dy + dz * dz;

                    if (dist3 >= dist) {
                        pos3 = position;
                        dist3 = dist;
                    }
                    if (dist2 >= dist) {
                        pos3 = pos2;
                        dist3 = dist2;
                        pos2 = position;
                        dist2 = dist;
                    }
                    if (dist1 >= dist) {
                        pos2 = pos1;
                        dist2 = dist1;
                        pos1 = position;
                        dist1 = dist;
                    }
                }
            }
        }

        this.c2me$dist1 = dist1;
        this.c2me$dist2 = dist2;
        this.c2me$dist3 = dist3;
        this.c2me$pos1 = pos1;
        this.c2me$pos2 = pos2;
        this.c2me$pos3 = pos3;
    }

    /**
     * @author ishland
     * @reason optimize
     */
    @Overwrite
    private AquiferSampler.FluidLevel getWaterLevel(long pos) {
        final int x = BlockPos.unpackLongX(pos);
        final int y = BlockPos.unpackLongY(pos);
        final int z = BlockPos.unpackLongZ(pos);
        final int index = this.index(x >> 4, Math.floorDiv(y, 12), z >> 4);
        AquiferSampler.FluidLevel fluidLevel = this.waterLevels[index];
        if (fluidLevel == null) {
            this.waterLevels[index] = fluidLevel = this.getFluidLevel(x, y, z);
        }
        return fluidLevel;
    }

    /**
     * @author ishland
     * @reason optimize
     */
    @Overwrite
    private int getFluidBlockY(int blockX, int blockY, int blockZ, AquiferSampler.FluidLevel defaultFluidLevel, int surfaceHeightEstimate, boolean bl) {
        final DensityFunction.UnblendedNoisePos pos = new DensityFunction.UnblendedNoisePos(blockX, blockY, blockZ);
        if (VanillaBiomeParameters.method_43718(this.erosionDensityFunction.sample(pos), this.depthDensityFunction.sample(pos))) {
            return DimensionType.field_35479;
        }
        final double surfaceProximity = bl ? MathHelper.clampedLerp(1.0, 0.0, (double) (surfaceHeightEstimate + 8 - blockY) / 64.0) : 0.0;
        final double floodedness = MathHelper.clamp(this.fluidLevelFloodednessNoise.sample(pos), -1.0, 1.0);
        // inlined lerpFromProgress(surfaceProximity, 1.0, 0.0, start, end), written this way to get the same rounding
        final double progress = -(surfaceProximity - 1.0);
        if (floodedness - (-0.3 + progress * (0.8 - -0.3)) > 0.0) {
            return defaultFluidLevel.y;
        } else if (floodedness - (-0.8 + progress * (0.4 - -0.8)) > 0.0) {
            return this.getNoiseBasedFluidLevel(blockX, blockY, blockZ, surfaceHeightEstimate);
        } else {
            return DimensionType.field_35479;
        }
    }

    @Unique
    private double c2me$calculateDensity(DensityFunction.NoisePos pos, AquiferSampler.FluidLevel fluidLevel1, AquiferSampler.FluidLevel fluidLevel2) {
        final int y = pos.blockY();
        final BlockState blockState1 = fluidLevel1.getBlockState(y);
        final BlockState blockState2 = fluidLevel2.getBlockState(y);
        if ((blockState1.isOf(Blocks.LAVA) && blockState2.isOf(Blocks.WATER)) || (blockState1.isOf(Blocks.WATER) && blockState2.isOf(Blocks.LAVA))) {
            return 2.0;
        }
        final int levelDifference = Math.abs(fluidLevel1.y - fluidLevel2.y);
        if (levelDifference == 0) {
            return 0.0;
        }
        final double q = c2me$getQ((double) y + 0.5 - 0.5 * (double) (fluidLevel1.y + fluidLevel2.y), (double) levelDifference / 2.0);
        return 2.0 * ((!(q < -2.0) && !(q > 2.0) ? this.c2me$sampleBarrier(pos) : 0.0) + q);
    }

    @Unique
    private double c2me$sampleBarrier(DensityFunction.NoisePos pos) {
        double barrier = this.c2me$barrier;
        if (Double.isNaN(barrier)) {
            this.c2me$barrier = barrier = this.barrierNoise.sample(pos);
        }
        return barrier;
    }

    @Unique
    private static double c2me$getQ(double e, double f) {
        final double o = f - Math.abs(e);
        if (e > 0.0) {
            return o > 0.0 ? o / 1.5 : o / 2.5;
        } else {
            final double p = 3.0 + o;
            return p > 0.0 ? p / 3.0 : p / 10.0;
        }
    }

    /**
     * @author ishland
     * @reason optimize
     */
    @Overwrite
    private BlockState getFluidBlockState(int blockX, int blockY, int blockZ, AquiferSampler.FluidLevel defaultFluidLevel, int fluidLevel) {
        if (fluidLevel <= -10 && fluidLevel != DimensionType.field_35479 && defaultFluidLevel.state != Blocks.LAVA.getDefaultState()) {
            final double d = this.fluidTypeNoise.sample(new DensityFunction.UnblendedNoisePos(blockX >> 6, Math.floorDiv(blockY, 40), blockZ >> 6));
            if (Math.abs(d) > 0.3) {
                return Blocks.LAVA.getDefaultState();
            }
        }

        return defaultFluidLevel.state;
    }

}
