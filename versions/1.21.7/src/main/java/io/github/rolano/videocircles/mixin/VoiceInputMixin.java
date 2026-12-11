package io.github.rolano.videocircles.mixin;

import de.maxhenkel.voicechat.voice.client.ClientManager;
import de.maxhenkel.voicechat.voice.client.MicThread;
import io.github.rolano.videocircles.VideoCircles;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=MicThread.class,remap=false)
abstract class VoiceInputMixin {
    @Inject(method="pollMic",at=@At("RETURN"),require=0)
    private void circlesMicrophone(CallbackInfoReturnable<short[]> cir) {
        if (Thread.currentThread()!=(Thread)(Object)this || !VideoCircles.listens(true)) return;
        var state=ClientManager.getPlayerStateManager();
        if (state.isMuted() || state.isDisabled()) return;
        var client=ClientManager.getClient();
        if (client!=null && client.getInitializationData()!=null && !client.getInitializationData().allowRecording()) return;
        VideoCircles.voice(null,cir.getReturnValue(),true,1,1);
    }
}
