package com.ishland.c2me.base.common.theinterface;

public interface IPendingWriteCounter {

    /**
     * Can be called from any thread
     *
     * @return the number of submitted chunks that aren't on disk yet and therefore kept in memory
     */
    int c2me$getPendingWriteCount();

}
