package io.github.rolano.videocircles;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.IntBuffer;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

final class Capture {
    private static final Identifier PREVIEW=Identifier.fromNamespaceAndPath("video_circles","capture_preview");
    private record Area(int x,int y,int width,int height) {}
    private record Preview(long time,NativeImage image) {}
    private final AtomicInteger pending=new AtomicInteger();
    private final ThreadPoolExecutor frames=new ThreadPoolExecutor(1,1,1,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2),task->{
                Thread worker=new Thread(task,"Video Clips frame preparation");
                worker.setDaemon(true);
                return worker;
            });

    Capture() {
        frames.allowCoreThreadTimeOut(true);
    }
    private final AtomicReference<Preview> incoming=new AtomicReference<>();
    private static final class Readback {
        GpuBuffer buffer;
        boolean busy;
    }

    private final Readback[] readbacks={new Readback(),new Readback()};
    private Recording lastSource;
    private int lastIndex=-1;
    private long previewDue;
    private GuiRenderState gui;
    private GuiRenderer renderer;
    private ClipTexture previewTexture;
    private volatile boolean closed;

    void capture(Minecraft mc,Recording active,Settings preview,long now,boolean withHud) {
        boolean editor=mc.gui.screen() instanceof PreviewScreen;
        if (closed || active==null && !editor) return;
        Settings shape=active==null?preview:active.settings;
        if (shape.includeHud!=withHud || pending.get()>=2) return;
        boolean show=editor || preview.preview;
        int idx=active==null?-1:active.frameIndex(now);
        boolean record=active!=null && (active!=lastSource || idx!=lastIndex);
        boolean updatePreview=show && now>=previewDue && (active==null || shape.fps<30 || record);
        if (!record && !updatePreview) return;
        var target=mc.gameRenderer.mainRenderTarget();
        if (Math.min(target.width,target.height)<32) return;
        if (record && !active.reserveCapture()) return;
        if (record) { lastSource=active; lastIndex=idx; }
        if (updatePreview) previewDue=now+33_000_000L;
        Settings snapshot=active==null?shape.copy():shape;
        pending.incrementAndGet();
        try {
            readFrame(target,(image,raw)->{
                if (image==null) {
                    complete(record?active:null,idx,null);
                    return;
                }
                try {
                    frames.execute(()->prepareFrame(image,raw,snapshot,record?active:null,idx,updatePreview,now));
                } catch (java.util.concurrent.RejectedExecutionException e) {
                    try (image) { }
                    finally { complete(record?active:null,idx,null); }
                }
            });
        } catch (RuntimeException e) {
            complete(record?active:null,idx,null);
            throw e;
        }
    }

    @FunctionalInterface
    private interface Downloaded {
        void accept(NativeImage image,boolean raw);
    }

    private void readFrame(RenderTarget target,Downloaded done) {
        var texture=target.getColorTexture();
        if (texture==null || texture.getFormat()!=GpuFormat.RGBA8_UNORM
                || java.nio.ByteOrder.nativeOrder()!=java.nio.ByteOrder.LITTLE_ENDIAN) {
            Screenshot.takeScreenshot(target,image->done.accept(image,false));
            return;
        }

        Readback slot=null;
        for (Readback candidate:readbacks) {
            if (!candidate.busy) { slot=candidate; break; }
        }
        if (slot==null) { done.accept(null,false); return; }

        int width=target.width,height=target.height;
        long bytes=(long)width*height*4;
        if (slot.buffer==null || slot.buffer.isClosed() || slot.buffer.size()!=bytes) {
            if (slot.buffer!=null) slot.buffer.close();
            slot.buffer=RenderSystem.getDevice().createBuffer(()->"Video Clips readback",
                    GpuBuffer.USAGE_COPY_DST|GpuBuffer.USAGE_MAP_READ,bytes);
        }

        Readback owned=slot;
        GpuBuffer buffer=owned.buffer;
        Runnable mapped=()->{
            NativeImage image=null;
            try {
                if (!closed) {
                    try (var view=buffer.map(true,false)) {
                        image=new NativeImage(width,height,false);
                        MemoryUtil.memCopy(MemoryUtil.memAddress(view.data()),image.getPointer(),bytes);
                    }
                }
            } catch (RuntimeException e) {
                if (image!=null) image.close();
                image=null;
                VideoCircles.LOG.warn("Could not read the recording framebuffer",e);
            } finally {
                owned.busy=false;
                if (closed) buffer.close();
            }
            done.accept(image,true);
        };
        owned.busy=true;
        try {
            RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(texture,buffer,0,0);
            RenderSystem.queueFencedTask(mapped);
        } catch (RuntimeException e) {
            owned.busy=false;
            buffer.close();
            owned.buffer=null;
            throw e;
        }
    }

    private static void normalizeReadback(NativeImage image) {
        int w=image.getWidth(),h=image.getHeight();
        IntBuffer p=MemoryUtil.memIntBuffer(image.getPointer(),w*h);
        for (int y=0;y<(h+1)/2;y++) {
            int top=y*w,bottom=(h-1-y)*w;
            for (int x=0;x<w;x++) {
                int a=p.get(top+x),b=p.get(bottom+x);
                p.put(top+x,b|0xff000000);
                p.put(bottom+x,a|0xff000000);
            }
        }
    }

    private void prepareFrame(NativeImage image,boolean raw,Settings shape,Recording recording,int index,boolean preview,long now) {
        byte[] rgb=null;
        try (image) {
            if (closed && recording==null) return;
            if (raw) normalizeReadback(image);
            Area from=source(image,shape);
            if (recording!=null) rgb=videoFrame(image,from,recording);
            if (preview && !closed) publishPreview(new Preview(now,previewFrame(image,from,shape)));
        } catch (RuntimeException e) {
            VideoCircles.LOG.warn("Could not prepare recording frame",e);
        } finally { complete(recording,index,rgb); }
    }

    private void complete(Recording recording,int index,byte[] rgb) {
        try {
            if (recording!=null) recording.completeCapture(index,rgb);
        } finally { pending.decrementAndGet(); }
    }

    private void publishPreview(Preview preview) {
        for (;;) {
            Preview old=incoming.get();
            if (closed || old!=null && old.time>preview.time) {
                preview.image.close();
                return;
            }
            if (incoming.compareAndSet(old,preview)) {
                if (old!=null) old.image.close();
                if (closed && incoming.compareAndSet(preview,null)) preview.image.close();
                return;
            }
        }
    }

    private static Area source(NativeImage image,Settings shape) {
        int w=image.getWidth(),h=image.getHeight();
        if (shape.shape==Settings.Shape.FULL) return new Area(0,0,w,h);
        int n=Math.min(w,h);
        return new Area((w-n)/2,(h-n)/2,n,n);
    }

    private static Area fit(Area from,int width,int height) {
        double scale=Math.min((double)width/from.width,(double)height/from.height);
        int w=Math.clamp((int)Math.round(from.width*scale),1,width);
        int h=Math.clamp((int)Math.round(from.height*scale),1,height);
        return new Area((width-w)/2,(height-h)/2,w,h);
    }

    private static NativeImage resized(NativeImage input,Area from,int w,int h) {
        NativeImage image=new NativeImage(w,h,false);
        try {
            input.resizeSubRectTo(from.x,from.y,from.width,from.height,image);
            return image;
        } catch (RuntimeException e) {
            image.close();
            throw e;
        }
    }

    private static byte[] videoFrame(NativeImage image,Area from,Recording recording) {
        int w=recording.size.width(),h=recording.size.height();
        Area fitted=fit(from,w,h);
        byte[] rgb=recording.acquireFrameBuffer();
        if (fitted.width!=w || fitted.height!=h) java.util.Arrays.fill(rgb,(byte)0);
        try (NativeImage fit=resized(image,from,fitted.width,fitted.height)) {
            IntBuffer src=MemoryUtil.memIntBuffer(fit.getPointer(),fitted.width*fitted.height);
            for (int y=0;y<fitted.height;y++) {
                int row=y*fitted.width;
                int dest=((h-1-y-fitted.y)*w+fitted.x)*3;
                for (int x=0;x<fitted.width;x++) {
                    int abgr=src.get(row+x);
                    rgb[dest++]=(byte)abgr;
                    rgb[dest++]=(byte)(abgr>>>8);
                    rgb[dest++]=(byte)(abgr>>>16);
                }
            }
        } catch (RuntimeException e) {
            recording.recycleFrameBuffer(rgb);
            throw e;
        }
        applyMask(recording.settings,rgb);
        return rgb;
    }

    private static NativeImage previewFrame(NativeImage image,Area from,Settings shape) {
        double scale=Math.min(1,512.0/Math.max(from.width,from.height));
        int w=Math.max(1,(int)Math.round(from.width*scale)),h=Math.max(1,(int)Math.round(from.height*scale));
        NativeImage result=resized(image,from,w,h);
        if (shape.hasCorners()) {
            IntBuffer pixels=MemoryUtil.memIntBuffer(result.getPointer(),w*h);
            for (int y=0;y<h;y++) {
                int inset=Settings.inset(shape.shape,h,y);
                for (int x=0;x<inset;x++) {
                    pixels.put(y*w+x,0);
                    pixels.put(y*w+w-1-x,0);
                }
            }
        }
        return result;
    }

    void draw(Minecraft mc,Recording active,Settings preview,long now,boolean editor) {
        if (closed || active==null && !editor) return;
        boolean show=editor || preview.preview;
        if (gui==null) {
            gui=new GuiRenderState();
            renderer=new GuiRenderer(gui,mc.gameRenderer.featureRenderDispatcher(),List.of());
        }
        var pendingPreview=incoming.getAndSet(null);
        if (pendingPreview!=null) {
            try (var image=pendingPreview.image) {
                if (show) {
                    if (previewTexture!=null && (previewTexture.getPixels().getWidth()!=image.getWidth() || previewTexture.getPixels().getHeight()!=image.getHeight())) {
                        previewTexture.close();
                        previewTexture=null;
                    }
                    if (previewTexture==null) {
                        NativeImage copy=new NativeImage(image.getWidth(),image.getHeight(),false);
                        copy.copyFrom(image);
                        previewTexture=new ClipTexture(mc,PREVIEW,copy);
                    } else {
                        previewTexture.getPixels().copyFrom(image);
                        previewTexture.upload();
                    }
                }
            }
        }

        gui.reset();
        var graphics=new GuiGraphicsExtractor(mc,gui,0,0);
        int width=graphics.guiWidth(),height=graphics.guiHeight();
        int elapsed=active==null ? 0 : (int)Math.clamp((now-active.start)/1_000_000_000L,0,Integer.MAX_VALUE);
        if (show && previewTexture!=null) {
            var box=preview.previewBounds(width,height,VideoCircles.previewAspect(mc));
            int x=box.x(),y=box.y(),w=box.width(),h=box.height();
            graphics.blit(PREVIEW,x,y,x+w,y+h,0,1,0,1);
            timer(mc,graphics,elapsed,x+w/2,y+h-13,false);
        } else if (active!=null) {
            timer(mc,graphics,elapsed,width-5,6,true);
        }
        renderer.render();
        renderer.endFrame();
    }

    private static void timer(Minecraft mc,GuiGraphicsExtractor g,int t,int x,int y,boolean right) {
        String time=String.format(java.util.Locale.ROOT,"%02d:%02d",t/60,t%60);
        int text=mc.font.width(time);
        int left=x-(right?text+12:(text+12)/2);
        g.fill(left,y,left+text+12,y+12,0xe8171922);
        g.fill(left+3,y+4,left+7,y+8,0xfffa263a);
        g.text(mc.font,time,left+10,y+2,0xffffffff);
    }

    void close() {
        closed=true;
        frames.shutdown();
        for (Readback slot:readbacks) {
            if (!slot.busy && slot.buffer!=null) slot.buffer.close();
        }
        var p=incoming.getAndSet(null);
        if (p!=null) p.image.close();
        if (previewTexture!=null) previewTexture.close();
        if (renderer!=null) renderer.close();
    }

    static void applyMask(Settings settings,byte[] data) {
        if (!settings.hasCorners()) return;
        int n=settings.resolution,rgb=settings.edge.rgb;
        byte r=(byte)(rgb>>>16),g=(byte)(rgb>>>8),b=(byte)rgb;
        for (int y=0;y<n;y++) {
            int inset=Settings.inset(settings.shape,n,y);
            for (int i=0;i<inset;i++) {
                int a=(y*n+i)*3,z=(y*n+n-1-i)*3;
                data[a]=data[z]=r;
                data[a+1]=data[z+1]=g;
                data[a+2]=data[z+2]=b;
            }
        }
    }
}
