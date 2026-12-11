package io.github.rolano.videocircles;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static io.github.rolano.videocircles.VideoCircles.tr;

final class PreviewScreen extends Screen {
    private final Screen parent;
    private final Settings s=VideoCircles.settings;
    private boolean drag;
    private double offsetX,offsetY;

    PreviewScreen(Screen parent) { super(tr("edit_preview")); this.parent=parent; }

    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        int base=width/2-143;
        addRenderableWidget(new AbstractSliderButton(base,height-26,130,20,tr("size",Math.round(s.scale*100)),(s.scale-.12)/.38) {
            @Override protected void updateMessage() { setMessage(tr("size",Math.round(s.scale*100))); }
            @Override protected void applyValue() { s.scale=.12+value*.38; }
        });
        addRenderableWidget(Button.builder(tr("reset"),b->{
            s.x=1; s.y=0; s.scale=.26; rebuildWidgets();
        }).bounds(base+134,height-26,74,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"),b->onClose()).bounds(base+212,height-26,74,20).build());
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics,int x,int y,float delta) {}

    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int mx,int my,float delta) {
        super.extractRenderState(graphics,mx,my,delta);
        graphics.fill(width/2-126,7,width/2+126,25,0xbb181826);
        graphics.centeredText(font,tr("drag"),width/2,12,0xffffffff);
    }

    @Override public boolean mouseClicked(MouseButtonEvent e,boolean doubleClick) {
        if (super.mouseClicked(e,doubleClick)) return true;
        var bounds=s.previewBounds(width,height,VideoCircles.previewAspect(minecraft));
        int x=bounds.x(),y=bounds.y();
        if (e.button()==InputConstants.getKey("key.mouse.left").getValue() && e.x()>=x && e.x()<x+bounds.width() && e.y()>=y && e.y()<y+bounds.height()) {
            offsetX=e.x()-x; offsetY=e.y()-y; drag=true;
            return true;
        }
        return false;
    }

    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {
        if (!drag) return super.mouseDragged(e,dx,dy);
        var bounds=s.previewBounds(width,height,VideoCircles.previewAspect(minecraft));
        int mx=Settings.marginX(width),my=Settings.marginY(height);
        s.x=Math.clamp((e.x()-offsetX-mx)/Math.max(1,width-bounds.width()-2*mx),0,1);
        s.y=Math.clamp((e.y()-offsetY-my)/Math.max(1,height-bounds.height()-2*my),0,1);
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent e) {
        if (drag) { drag=false; return true; }
        return super.mouseReleased(e);
    }

    @Override public void onClose() { s.save(); minecraft.gui.setScreen(parent); }
}
