package com.ishland.c2me.client.uncapvd.mixin;

import net.minecraft.client.render.BackgroundRenderer;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(BackgroundRenderer.class)
public class MixinBackgroundRenderer {

    // the sky color blend factor becomes negative above 32
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true)
    private static int clampViewDistance(int viewDistance) {
        return MathHelper.clamp(viewDistance, 2, 32);
    }

}
