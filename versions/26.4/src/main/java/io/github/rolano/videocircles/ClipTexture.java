package io.github.rolano.videocircles;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

final class ClipTexture implements AutoCloseable {
    private final Minecraft minecraft;
    private final Identifier id;
    private final NativeImage image;
    private final TextureResources texture;

    ClipTexture(Minecraft minecraft,Identifier id,NativeImage image) {
        this.minecraft=minecraft;
        this.id=id;
        this.image=image;
        texture=TextureResources.from2dImage(()->"Video Clips",image);
        minecraft.getTextureManager().registerProvider(id,new ExternalTextureProvider(texture));
    }

    NativeImage getPixels() { return image; }
    void upload() { image.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(),texture.texture()); }

    @Override public void close() {
        minecraft.getTextureManager().release(id);
        texture.close();
        image.close();
    }
}
