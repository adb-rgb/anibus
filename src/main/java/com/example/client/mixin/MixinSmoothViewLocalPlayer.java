package com.example.client.mixin;

import net.anubis.client.easyplace.util.SmoothView;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Environment(EnvType.CLIENT)
@Mixin({LocalPlayer.class})
public abstract class MixinSmoothViewLocalPlayer {
    @Inject(
        method = {"getViewYRot"},
        at = {@At("HEAD")},
        cancellable = true
    )
    private void anubis$smoothYaw(float partialTick, CallbackInfoReturnable<Float> cir) {
        LocalPlayer self = (LocalPlayer)(Object)this;
        if (SmoothView.enabled() && !self.isPassenger()) {
            cir.setReturnValue(SmoothView.yaw(self.getYRot(), self.getXRot()));
        }
    }

    @Inject(
        method = {"getViewXRot"},
        at = {@At("HEAD")},
        cancellable = true
    )
    private void anubis$smoothPitch(float partialTick, CallbackInfoReturnable<Float> cir) {
        LocalPlayer self = (LocalPlayer)(Object)this;
        if (SmoothView.enabled() && !self.isPassenger()) {
            cir.setReturnValue(SmoothView.pitch(self.getYRot(), self.getXRot()));
        }
    }
}
