package io.github.rolano.videocircles.mixin;

import io.github.rolano.videocircles.VideoCircles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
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
    private void videoCircles$handleKey(long window,int action,KeyEvent event,CallbackInfo ci) {
        if (window==minecraft.getWindow().handle() && VideoCircles.handleKey(minecraft,event,action)) ci.cancel();
    }
}
