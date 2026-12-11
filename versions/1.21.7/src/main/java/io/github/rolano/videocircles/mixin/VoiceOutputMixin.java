package io.github.rolano.videocircles.mixin;

import de.maxhenkel.voicechat.voice.client.AudioChannel;
import de.maxhenkel.voicechat.voice.client.InitializationData;
import io.github.rolano.videocircles.VideoCircles;
import java.util.UUID;
import java.util.function.Supplier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=AudioChannel.class,remap=false)
abstract class VoiceOutputMixin {
    @Shadow @Final private UUID uuid;
    @Shadow @Final private InitializationData initializationData;
    @Unique private float circlesVolume=1;

    @ModifyVariable(method="writeToSpeaker",at=@At("STORE"),index=4,require=0)
    private float circlesGain(float gain) { circlesVolume=gain; return gain; }

    @Inject(method="appendRecording",at=@At("HEAD"),require=0)
    private void circlesSpeaker(Supplier<short[]> pcm,CallbackInfo ci) {
        if (!VideoCircles.listens(false) || !initializationData.allowRecording() || circlesVolume <= 0) return;
        try { VideoCircles.voice(uuid,pcm.get(),false,2,circlesVolume); }
        catch (RuntimeException ignored) {}
    }
}
