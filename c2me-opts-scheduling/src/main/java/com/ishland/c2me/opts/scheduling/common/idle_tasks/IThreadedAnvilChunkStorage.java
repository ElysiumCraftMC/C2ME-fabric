package com.ishland.c2me.opts.scheduling.common.idle_tasks;

public interface IThreadedAnvilChunkStorage {

    /**
     * @return whether a chunk is saved
     */
    boolean c2me$runOneChunkAutoSave();

}
