package com.ishland.c2me.tests.e2e.mixin;

import com.ishland.c2me.tests.e2e.E2ETests;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public class MixinMinecraftServer {

    @Unique
    private boolean ranE2ETests = false;

    @Inject(method = "tick", at = @At("RETURN"))
    private void onTick(CallbackInfo ci) {
        if (this.ranE2ETests) return;
        this.ranE2ETests = true;
        E2ETests.run((MinecraftServer) (Object) this);
    }

}
