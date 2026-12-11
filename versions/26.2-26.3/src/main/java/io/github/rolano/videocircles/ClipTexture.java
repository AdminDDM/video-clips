package io.github.rolano.videocircles;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

final class ClipTexture implements AutoCloseable {
    private final Minecraft minecraft;
    private final Identifier id;
    private final DynamicTexture texture;

    ClipTexture(Minecraft minecraft, Identifier id, NativeImage image) {
        this.minecraft=minecraft;
        this.id=id;
        texture=new DynamicTexture(()->"Video Clips",image);
        minecraft.getTextureManager().register(id,texture);
    }

    NativeImage getPixels() { return texture.getPixels(); }
    void upload() { texture.upload(); }

    @Override public void close() { minecraft.getTextureManager().release(id); }
}
