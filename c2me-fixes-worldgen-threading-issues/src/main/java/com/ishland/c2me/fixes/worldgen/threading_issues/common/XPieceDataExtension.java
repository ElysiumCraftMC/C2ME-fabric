package com.ishland.c2me.fixes.worldgen.threading_issues.common;

/**
 * Piece data is shared between all structures, while the generated count is specific to the structure being generated
 */
public interface XPieceDataExtension {

    ThreadLocal<Integer> c2me$getGeneratedCountThreadLocal();

    default void c2me$setGeneratedCount(int value) {
        if (value == 0) {
            this.c2me$getGeneratedCountThreadLocal().remove();
        } else {
            this.c2me$getGeneratedCountThreadLocal().set(value);
        }
    }

}
