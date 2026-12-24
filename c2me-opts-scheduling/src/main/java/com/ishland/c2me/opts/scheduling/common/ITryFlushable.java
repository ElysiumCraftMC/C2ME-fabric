package com.ishland.c2me.opts.scheduling.common;

import it.unimi.dsi.fastutil.longs.LongSet;

public interface ITryFlushable {

    LongSet c2me$getChunksToFlush();

    /**
     * Removes flushed chunks from the set
     *
     * @return true if everything is flushed, false if some chunks are still loading
     */
    boolean c2me$tryFlush(LongSet pendingChunks);

}
