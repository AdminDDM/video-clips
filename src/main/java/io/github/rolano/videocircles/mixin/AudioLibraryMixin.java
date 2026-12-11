package io.github.rolano.videocircles.mixin;

import com.mojang.blaze3d.audio.Library;
import io.github.rolano.videocircles.GameAudio;
import java.nio.IntBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Library.class)
abstract class AudioLibraryMixin {
    @Redirect(method="init",at=@At(value="INVOKE",target="Lorg/lwjgl/openal/ALC10;alcCreateContext(JLjava/nio/IntBuffer;)J"))
    private long circlesCreate(long device,IntBuffer attrs) { return GameAudio.create(device,attrs); }

    @Redirect(method="cleanup",at=@At(value="INVOKE",target="Lorg/lwjgl/openal/ALC10;alcDestroyContext(J)V"))
    private void circlesDestroy(long context) { GameAudio.destroy(context); }
}
