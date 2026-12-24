package com.ishland.c2me.threading.worldgen.common;

import com.ibm.asyncutil.locks.AsyncLock;

public interface IWorldGenLockable {

    AsyncLock getWorldGenSingleThreadedLock();

}
