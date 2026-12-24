package com.ishland.c2me.notickvd.mixin;

import com.ishland.c2me.notickvd.common.IChunkHolder;
import com.ishland.c2me.notickvd.common.IServerChunkManager;
import com.mojang.datafixers.util.Either;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.WorldChunk;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.CompletableFuture;

@Mixin(ChunkHolder.class)
public abstract class MixinChunkHolder implements IChunkHolder {

    @Shadow public abstract CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> getAccessibleFuture();

    @Shadow @Nullable public abstract WorldChunk getWorldChunk();

    @Shadow public abstract ChunkPos getPos();

    @Unique
    @Override
    public WorldChunk getAccessibleChunk() {
        final CompletableFuture<Either<WorldChunk, ChunkHolder.Unloaded>> future = this.getAccessibleFuture();
        if (future.isCompletedExceptionally()) return null; // failed to load, getNow would throw
        final Either<WorldChunk, ChunkHolder.Unloaded> either = future.getNow(null);
        return either == null ? null : either.left().orElseGet(this::getWorldChunk);
    }

    @Redirect(method = {"markForBlockUpdate", "markForLightUpdate"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/world/ChunkHolder;getWorldChunk()Lnet/minecraft/world/chunk/WorldChunk;"), require = 2)
    private WorldChunk redirectWorldChunk(ChunkHolder chunkHolder) {
        final WorldChunk tickingChunk = this.getWorldChunk();
        if (tickingChunk != null) return tickingChunk;
        final WorldChunk accessibleChunk = this.getAccessibleChunk();
        if (accessibleChunk != null && accessibleChunk.getWorld() instanceof ServerWorld serverWorld) {
            ((IServerChunkManager) serverWorld.getChunkManager()).c2me$requestNoTickBroadcast((ChunkHolder) (Object) this);
        }
        return accessibleChunk;
    }

}
