package io.github.rolano.videocircles.qa.mixin;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import io.github.rolano.videocircles.VideoQa;
@Mixin(Minecraft.class)
public abstract class VideoQaMixin {
    @Inject(method="tick",at=@At("TAIL"))
    private void videoqa$tick(CallbackInfo ci){VideoQa.tick((Minecraft)(Object)this);}
}
