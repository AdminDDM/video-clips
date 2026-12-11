package io.github.rolano.videocircles;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static io.github.rolano.videocircles.VideoCircles.tr;

final class OptionsScreen extends Screen {
    private final Screen parent;
    private final Settings s=VideoCircles.settings;
    private EditBox res, fps, rate;
    private int x,top;

    OptionsScreen(Screen parent) { super(tr("title")); this.parent=parent; }

    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        x=width/2-145;
        top=Math.max(17,(height-200)/2);
        button(tr("shape",tr("shape."+s.shape.name().toLowerCase(Locale.ROOT))),x,top,143,()-> {
            update();
            s.shape=Settings.Shape.values()[(s.shape.ordinal()+1)%Settings.Shape.values().length];
            rebuildWidgets();
        });
        Button edge=button(tr("edge",tr("edge."+s.edge.name().toLowerCase(Locale.ROOT))),x+147,top,143,()->{
            update();
            s.edge=Settings.Edge.values()[(s.edge.ordinal()+1)%Settings.Edge.values().length];
            rebuildWidgets();
        });
        edge.active=s.hasCorners();

        button(tr("low"),x,top+24,70,()->preset(256,15,500));
        button(tr("normal"),x+73,top+24,70,()->preset(512,30,2000));
        button(tr("high"),x+146,top+24,70,()->preset(1080,30,8000));
        button(tr("maximum"),x+219,top+24,71,()->preset(1440,60,20000));

        res=box(s.shape==Settings.Shape.FULL?"full_resolution":"resolution",x,top+61,s.resolution);
        fps=box("fps",x+98,top+61,s.fps);
        rate=box("bitrate",x+196,top+61,s.kbps);

        button(tr("preview",toggle(s.preview)),x,top+101,143,()->{
            update(); s.preview=!s.preview; rebuildWidgets();
        });
        button(tr("edit_preview"),x+147,top+101,143,()->{
            update(); s.save(); minecraft.gui.setScreen(new PreviewScreen(this));
        });
        button(tr("game",toggle(s.game)),x,top+124,94,()->{
            update(); s.game=!s.game; rebuildWidgets();
        });
        button(tr("mic",toggle(s.mic)),x+98,top+124,94,()->{
            update(); s.mic=!s.mic; rebuildWidgets();
        });
        button(tr("voice",toggle(s.voice)),x+196,top+124,94,()->{
            update(); s.voice=!s.voice; rebuildWidgets();
        });
        button(tr("limit",toggle(s.limit)),x,top+148,143,()->{
            update(); s.limit=!s.limit; rebuildWidgets();
        });
        button(tr("open"),x+147,top+148,143,()->VideoCircles.openFolder(minecraft));
        button(tr("include_hud",toggle(s.includeHud)),x,top+172,290,()->{
            update(); s.includeHud=!s.includeHud; rebuildWidgets();
        });
        button(tr("gallery"),x,top+197,290,this::openGallery);
    }

    void openGallery() {
        update(); s.save(); minecraft.gui.setScreen(new GalleryScreen(this));
    }

    private Button button(Component text,int a,int b,int w,Runnable action) {
        return addRenderableWidget(Button.builder(text,ignored->action.run()).bounds(a,b,w,20).build());
    }

    private EditBox box(String id,int a,int b,int value) {
        EditBox input=new EditBox(font,a,b,94,19,tr(id));
        input.setMaxLength(5);
        input.setValue(Integer.toString(value));
        return addRenderableWidget(input);
    }

    private int value(EditBox box,int fallback) {
        try { return Integer.parseInt(box.getValue()); } catch (NumberFormatException e) { return fallback; }
    }

    private Component toggle(boolean value) {
        return Component.translatable(value?"options.on":"options.off");
    }

    private void update() {
        if (res!=null) {
            s.resolution=value(res,s.resolution);
            s.fps=value(fps,s.fps);
            s.kbps=value(rate,s.kbps);
            s.normalize();
        }
    }

    private void preset(int r,int f,int b) {
        s.resolution=r;s.fps=f;s.kbps=b;
        rebuildWidgets();
    }

    @Override public boolean mouseClicked(MouseButtonEvent event,boolean doubleClick) {
        if (VideoCircles.menuMouse(event)) { onClose(); return true; }
        return super.mouseClicked(event,doubleClick);
    }

    @Override public void onClose() {
        update(); s.save(); minecraft.gui.setScreen(parent);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int mouseX,int mouseY,float delta) {
        super.extractRenderState(graphics,mouseX,mouseY,delta);
        graphics.centeredText(font,title,width/2,top-17,0xffffffff);
        graphics.centeredText(font,tr(s.shape==Settings.Shape.FULL?"full_resolution":"resolution"),x+47,top+50,0xffeeeeee);
        graphics.centeredText(font,tr("fps"),x+145,top+50,0xffeeeeee);
        graphics.centeredText(font,tr("bitrate"),x+243,top+50,0xffeeeeee);
        int b=Math.clamp(value(rate,s.kbps),200,20000);
        int approx=Math.round((b+(s.game||s.voice||s.mic?96:0))*.0075f);
        var target=minecraft.gameRenderer.mainRenderTarget();
        var dim=s.dimensions(target.width,target.height,value(res,s.resolution));
        graphics.centeredText(font,Component.literal(dim.width()+"×"+dim.height()+" · ").append(tr("estimate",approx)),width/2,top+85,0xffaaaaaa);
    }
}
