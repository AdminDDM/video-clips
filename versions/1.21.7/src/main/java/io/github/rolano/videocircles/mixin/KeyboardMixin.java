package io.github.rolano.videocircles.mixin;

import io.github.rolano.videocircles.VideoCircles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardMixin {
    @Shadow @Final private Minecraft minecraft;

    @Inject(method="keyPress",at=@At("HEAD"),cancellable=true)
    private void videoCircles$handleKey(long window,int keyCode,int scanCode,int action,int modifiers,CallbackInfo ci) {
        if (window==minecraft.getWindow().getWindow() && VideoCircles.handleKey(minecraft,keyCode,scanCode,action)) ci.cancel();
    }
}
