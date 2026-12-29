package io.github.rolano.videocircles.mixin;

import io.github.rolano.videocircles.VideoCircles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GuiCaptureMixin {
    @Inject(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/render/GuiRenderer;render()V"))
    private void clipsBeforeGui(CallbackInfo ci) {
        VideoCircles.beforeGui(Minecraft.getInstance());
    }

    @Inject(method="renderLevel",at=@At(value="INVOKE",target="Lnet/minecraft/client/renderer/DebugCrosshairRenderer;render(Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V"),require=0)
    private void clipsBeforeDebugCrosshair(CallbackInfo ci) {
        VideoCircles.beforeGui(Minecraft.getInstance());
    }

    @Inject(method="renderLevel",at=@At(value="INVOKE",target="Lnet/minecraft/client/renderer/GameRenderer;render3dHud(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/OptionsRenderState;Z)V"),require=0)
    private void clipsBefore3dHud(CallbackInfo ci) {
        VideoCircles.beforeGui(Minecraft.getInstance());
    }

    @Inject(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/render/GuiRenderer;endFrame()V",shift=At.Shift.AFTER))
    private void clipsAfterGui(CallbackInfo ci) {
        VideoCircles.onFrame(Minecraft.getInstance());
    }
}
