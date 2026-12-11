package io.github.rolano.videocircles.mixin;

import io.github.rolano.videocircles.VideoCircles;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GuiCaptureMixin {
    @Inject(method="render",at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/pipeline/RenderTarget;bindWrite(Z)V"))
    private void circlesBeforeGui(DeltaTracker tracker, boolean tick, CallbackInfo ci) {
        VideoCircles.beforeGui(Minecraft.getInstance());
    }
}
