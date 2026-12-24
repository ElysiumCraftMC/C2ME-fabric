package com.ishland.c2me.notickvd.mixin;

import com.ishland.c2me.base.common.util.FilteringIterable;
import com.ishland.c2me.notickvd.common.IChunkHolder;
import com.ishland.c2me.notickvd.common.IChunkTicketManager;
import com.ishland.c2me.notickvd.common.IServerChunkManager;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ChunkTicketManager;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerChunkManager.class)
public class MixinServerChunkManager implements IServerChunkManager {

    @Shadow @Final private ChunkTicketManager ticketManager;

    @Unique
    private final ReferenceLinkedOpenHashSet<ChunkHolder> c2me$noTickBroadcasts = new ReferenceLinkedOpenHashSet<>();

    @Override
    public void c2me$requestNoTickBroadcast(ChunkHolder holder) {
        this.c2me$noTickBroadcasts.add(holder);
    }

    /**
     * Vanilla only sends updates of ticking chunks, and some mods (e.g. ServerCore) replace that part
     */
    @Inject(method = "tickChunks", at = @At("RETURN"))
    private void broadcastNoTickUpdates(CallbackInfo ci) {
        if (this.c2me$noTickBroadcasts.isEmpty()) return;
        for (ChunkHolder holder : this.c2me$noTickBroadcasts) {
            final WorldChunk chunk = ((IChunkHolder) holder).getAccessibleChunk();
            if (chunk != null) holder.flushUpdates(chunk);
        }
        this.c2me$noTickBroadcasts.clear();
    }

    // not redirecting iterateEntities() here as lithium (mixin.experimental.spawning) does the same
    @ModifyArg(method = "tickChunks", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/SpawnHelper;setupSpawn(ILjava/lang/Iterable;Lnet/minecraft/world/SpawnHelper$ChunkSource;Lnet/minecraft/world/SpawnDensityCapper;)Lnet/minecraft/world/SpawnHelper$Info;"), index = 1)
    private Iterable<Entity> excludeNoTickEntities(Iterable<Entity> entities) {
        final LongSet noTickOnlyChunks = ((IChunkTicketManager) this.ticketManager).getNoTickOnlyChunks();
        if (noTickOnlyChunks == null) return entities;
        return new FilteringIterable<>(entities, entity -> !noTickOnlyChunks.contains(entity.getChunkPos().toLong()));
    }

}
