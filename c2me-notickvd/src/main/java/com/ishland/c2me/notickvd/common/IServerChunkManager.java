package com.ishland.c2me.notickvd.common;

import net.minecraft.server.world.ChunkHolder;

public interface IServerChunkManager {

    /**
     * Must be called on the server thread
     *
     * @param holder a chunk that isn't ticking and has block or light updates to be sent to players
     */
    void c2me$requestNoTickBroadcast(ChunkHolder holder);

}
