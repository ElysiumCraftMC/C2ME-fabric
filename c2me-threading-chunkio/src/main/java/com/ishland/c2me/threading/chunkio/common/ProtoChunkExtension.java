package com.ishland.c2me.threading.chunkio.common;

import net.minecraft.util.math.ChunkPos;

import java.util.BitSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public interface ProtoChunkExtension {

    void setBlendingInfo(ChunkPos pos, List<BitSet> bitSet);

    boolean getNeedBlending();

    /**
     * Completed when the POI data of the chunk is loaded on the server thread
     */
    void c2me$setMainThreadLoadFuture(CompletableFuture<Void> future);

    CompletableFuture<Void> c2me$getMainThreadLoadFuture();

}
