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
    @Inject(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
    private void circlesBeforeGui(DeltaTracker tracker, boolean tick, CallbackInfo ci) {
        VideoCircles.beforeGui(Minecraft.getInstance());
    }

    @Inject(method="renderLevel",at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/components/DebugScreenOverlay;render3dCrosshair(Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V"))
    private void circlesBeforeDebugCrosshair(DeltaTracker tracker, CallbackInfo ci) {
        VideoCircles.beforeGui(Minecraft.getInstance());
    }
}
