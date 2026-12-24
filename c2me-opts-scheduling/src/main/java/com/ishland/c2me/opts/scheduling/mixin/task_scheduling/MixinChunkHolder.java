package com.ishland.c2me.opts.scheduling.mixin.task_scheduling;

import com.ishland.c2me.opts.scheduling.common.DuckChunkHolder;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.light.LightingProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicIntegerArray;

@Mixin(ChunkHolder.class)
public abstract class MixinChunkHolder implements DuckChunkHolder {

    @Unique
    private static final LightType[] c2me$LIGHT_TYPES = LightType.values();

    @Shadow public abstract void markForLightUpdate(LightType lightType, int y);

    @Shadow @Final private LightingProvider lightingProvider;

    @Unique
    private AtomicIntegerArray[] c2me$dirtyLightSections;

    @Unique
    private AtomicBoolean c2me$scheduledLightUndirty;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onInit(CallbackInfo ci) {
        final AtomicIntegerArray[] sections = new AtomicIntegerArray[c2me$LIGHT_TYPES.length];
        for (int i = 0; i < sections.length; i++) {
            sections[i] = new AtomicIntegerArray(this.lightingProvider.getTopY() - this.lightingProvider.getBottomY() + 1);
        }
        this.c2me$scheduledLightUndirty = new AtomicBoolean(false);
        this.c2me$dirtyLightSections = sections;
    }

    @Override
    public void c2me$queueLightSectionDirty(LightType lightType, int sectionY) {
        final AtomicIntegerArray sections = this.c2me$dirtyLightSections[lightType.ordinal()];
        final int index = sectionY - this.lightingProvider.getBottomY();
        if (index >= 0 && index < sections.length()) sections.set(index, 1);
    }

    @Override
    public boolean c2me$shouldScheduleUndirty() {
        return this.c2me$scheduledLightUndirty.compareAndSet(false, true);
    }

    @Override
    public void c2me$undirtyLight() {
        // must be cleared before reading the sections, otherwise updates queued in the meantime are lost
        this.c2me$scheduledLightUndirty.set(false);
        final int bottomY = this.lightingProvider.getBottomY();
        for (LightType lightType : c2me$LIGHT_TYPES) {
            final AtomicIntegerArray sections = this.c2me$dirtyLightSections[lightType.ordinal()];
            for (int i = 0; i < sections.length(); i++) {
                if (sections.get(i) != 0 && sections.compareAndSet(i, 1, 0)) {
                    this.markForLightUpdate(lightType, i + bottomY);
                }
            }
        }
    }

}
