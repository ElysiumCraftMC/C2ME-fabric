package com.ishland.c2me.base.common.scheduler;

public interface ScheduledTask {

    /**
     * @return whether the task can run now, if not then it either has arranged to be enqueued again or is finished
     */
    boolean tryPrepare();

    /**
     * @param postAction executed on the executor of the scheduling manager after the task is finished
     */
    void runTask(Runnable postAction);

    long centerPos();

    /**
     * @return whether the task doesn't occupy a worker, which are started immediately regardless of priority
     */
    boolean isAsync();

}
