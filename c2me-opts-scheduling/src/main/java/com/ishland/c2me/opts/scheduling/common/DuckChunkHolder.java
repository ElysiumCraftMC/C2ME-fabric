package com.ishland.c2me.opts.scheduling.common;

import net.minecraft.world.LightType;

public interface DuckChunkHolder {

    /**
     * Can be called from any thread
     */
    void c2me$queueLightSectionDirty(LightType lightType, int sectionY);

    /**
     * Can be called from any thread
     *
     * @return whether the caller has to schedule {@link #c2me$undirtyLight()}
     */
    boolean c2me$shouldScheduleUndirty();

    /**
     * Must be called on the server thread
     */
    void c2me$undirtyLight();

}
