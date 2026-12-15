package io.github.rolano.videocircles;

import com.mojang.blaze3d.opengl.GlTexture;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import org.lwjgl.system.MemoryStack;
import static org.lwjgl.opengl.GL32C.*;

final class Capture {
    private int source,cropped,texture,cropWidth,cropHeight;
    private int clean,cleanTexture,cleanWidth,cleanHeight;
    private boolean cleanReady;
    private Recording scheduledOwner;
    private int scheduledIndex=-1;
    private final java.util.ArrayDeque<Read> pending = new java.util.ArrayDeque<>();
    private final int[] buffers = new int[3], lengths = new int[3];
    private record Read(Recording recording,int index,int slot,int length,long sync) {}


    private record Area(int x,int y,int width,int height) {
        int right(){return x+width;}
        int top(){return y+height;}
    }
    private static final int[] SEGMENTS = {0x3f,0x06,0x5b,0x4f,0x66,0x6d,0x7d,0x07,0x7f,0x6f};

    void beforeGui(Minecraft mc) {
        if (cleanReady) return;
        var target=mc.getMainRenderTarget();
        if (!(target.getColorTexture() instanceof GlTexture image)) return;
        int w=target.width,h=target.height;
        if (Math.min(w,h)<32) return;
        int savedRead=glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int savedDraw=glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int savedTex=glGetInteger(GL_TEXTURE_BINDING_2D);
        int savedUnpack=glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean scissor=glIsEnabled(GL_SCISSOR_TEST);
        try {
            glDisable(GL_SCISSOR_TEST);
            bindSource(image);
            if (clean==0) clean=glGenFramebuffers();
            if (cleanTexture==0) cleanTexture=glGenTextures();
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,clean);
            if (cleanWidth!=w || cleanHeight!=h) {
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
                glBindTexture(GL_TEXTURE_2D,cleanTexture);
                glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,0L);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,cleanTexture,0);
                glDrawBuffer(GL_COLOR_ATTACHMENT0);
                if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                    throw new IllegalStateException("Recording framebuffer unavailable");
                cleanWidth=w;
                cleanHeight=h;
            }
            glBlitFramebuffer(0,0,w,h,0,0,w,h,GL_COLOR_BUFFER_BIT,GL_NEAREST);
            cleanReady=true;
        } finally {
            glBindFramebuffer(GL_READ_FRAMEBUFFER,savedRead);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,savedDraw);
            glBindTexture(GL_TEXTURE_2D,savedTex);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,savedUnpack);
            if (scissor) glEnable(GL_SCISSOR_TEST);
        }
    }

    private void bindSource(GlTexture image) {
        if (source==0) source=glGenFramebuffers();
        glBindFramebuffer(GL_READ_FRAMEBUFFER,source);
        glFramebufferTexture2D(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,image.glId(),0);
        glReadBuffer(GL_COLOR_ATTACHMENT0);
    }

    void draw(Minecraft mc, Recording active, Settings preview, long now, boolean editor) {
        pump();
        if (scheduledOwner!=active) { scheduledOwner=active; scheduledIndex=-1; }
        boolean hasClean=cleanReady;
        cleanReady=false;
        if (active == null && !editor) return;
        var target = mc.getMainRenderTarget();
        if (!(target.getColorTexture() instanceof GlTexture image)) return;
        int w = mc.getWindow().getWidth(), h = mc.getWindow().getHeight();
        if (Math.min(w,h)<32) return;
        int frame = active == null ? -1 : active.frameIndex(now);
        boolean record = active != null && frame != scheduledIndex;
        boolean show = editor || preview.preview;
        if (!record && !show && active==null) return;
        Settings shape=active==null?preview:active.settings;
        if (!shape.includeHud && !hasClean) return;

        int savedRead = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int savedDraw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int savedTex = glGetInteger(GL_TEXTURE_BINDING_2D);
        int savedPack = glGetInteger(GL_PACK_ALIGNMENT);
        int savedPbo = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        int savedUnpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
        try (MemoryStack mem = MemoryStack.stackPush()) {
            var box = mem.mallocInt(4);
            var solid = mem.mallocFloat(4);
            glGetIntegerv(GL_SCISSOR_BOX,box);
            try {
                glDisable(GL_SCISSOR_TEST);
                if (shape.includeHud) bindSource(image);
                else glBindFramebuffer(GL_READ_FRAMEBUFFER,clean);
                int frameSource=shape.includeHud?source:clean;
                int tw=shape.includeHud?target.width:cleanWidth,th=shape.includeHud?target.height:cleanHeight;
                int side=Math.min(tw,th);
                boolean full=shape.shape==Settings.Shape.FULL;
                Area from=full?new Area(0,0,tw,th):new Area((tw-side)/2,(th-side)/2,side,side);

                if (record) {
                    int rw=active.size.width(),rh=active.size.height();
                    glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
                    prepare(rw,rh);
                    glBindFramebuffer(GL_DRAW_FRAMEBUFFER,cropped);
                    Area destination=fit(from,rw,rh);
                    if (destination.width!=rw || destination.height!=rh)
                        glClearBufferfv(GL_COLOR,0,solid.put(0,0).put(1,0).put(2,0).put(3,1));
                    blit(from,destination);
                    glBindFramebuffer(GL_READ_FRAMEBUFFER,cropped);
                    glPixelStorei(GL_PACK_ALIGNMENT,1);
                    enqueue(active,frame,rw,rh);
                    glBindFramebuffer(GL_READ_FRAMEBUFFER,frameSource);
                }

                glBindFramebuffer(GL_DRAW_FRAMEBUFFER,0);
                int elapsed = active == null ? 0 : (int)Math.clamp((now-active.start)/1_000_000_000L,0,Integer.MAX_VALUE);
                glEnable(GL_SCISSOR_TEST);
                if (show) {
                    var boxSize=preview.previewBounds(w,h,VideoCircles.previewAspect(mc));
                    int n=boxSize.height(),x=boxSize.x(),y=h-boxSize.y()-n;
                    int bw=boxSize.width();
                    if (!shape.hasCorners()) {
                        Area mapped=fit(from,bw,n);
                        if (mapped.width!=bw || mapped.height!=n) rect(solid,x,y,bw,n,0,0,0);
                        glScissor(x,y,bw,n);
                        blit(from,new Area(x+mapped.x,y+mapped.y,mapped.width,mapped.height));
                    } else {
                        int run=0,inset=Settings.inset(shape.shape,n,0);
                        for (int i=1;i<=n;i++) {
                            int next=i<n?Settings.inset(shape.shape,n,i):-1;
                            if (next!=inset) {
                                if (n-2*inset>0) {
                                    glScissor(x+inset,y+run,n-2*inset,i-run);
                                    blit(from,new Area(x,y,bw,n));
                                }
                                run=i;
                                inset=next;
                            }
                        }
                    }
                    int u=Math.max(1,w/490);
                    timer(solid,elapsed,x+bw/2-16*u,Math.max(2,y+5*u),u);
                } else if (active != null) {
                    int u=Math.max(1,w/490);
                    timer(solid,elapsed,w-w/64-40*u,h-h/55-9*u,u);
                }
            } finally {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,savedRead);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER,savedDraw);
                glBindTexture(GL_TEXTURE_2D,savedTex);
                glBindBuffer(GL_PIXEL_PACK_BUFFER,savedPbo);
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,savedUnpack);
                glPixelStorei(GL_PACK_ALIGNMENT,savedPack);
                glScissor(box.get(0),box.get(1),box.get(2),box.get(3));
                if (!scissor) glDisable(GL_SCISSOR_TEST);
            }
        }
    }

    private void enqueue(Recording recording,int frame,int rw,int rh) {
        if(pending.size()==buffers.length || !recording.reserveCapture()) return;
        int slot=0;
        outer: for(;slot<buffers.length;slot++){
            for(Read read:pending) if(read.slot==slot) continue outer;
            break;
        }
        int length=rw*rh*3;
        long sync=0;
        boolean queued=false;
        try {
            if(buffers[slot]==0) buffers[slot]=glGenBuffers();
            glBindBuffer(GL_PIXEL_PACK_BUFFER,buffers[slot]);
            if(lengths[slot]!=length){
                glBufferData(GL_PIXEL_PACK_BUFFER,length,GL_STREAM_READ);
                lengths[slot]=length;
            }
            glReadPixels(0,0,rw,rh,GL_RGB,GL_UNSIGNED_BYTE,0L);
            sync=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(sync==0) throw new IllegalStateException("Recording fence unavailable");
            pending.addLast(new Read(recording,frame,slot,length,sync));
            queued=true;
            scheduledIndex=frame;
        } finally {
            if(!queued) {
                if(sync!=0) glDeleteSync(sync);
                // The driver retains outstanding GL operations when the object is deleted.
                if(buffers[slot]!=0) glDeleteBuffers(buffers[slot]);
                buffers[slot]=lengths[slot]=0;
                recording.completeCapture(-1,null);
            }
        }
    }

    void pump() {
        if(pending.isEmpty()) return;
        int saved=glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            while(!pending.isEmpty()){
                Read read=pending.peekFirst();
                int status=glClientWaitSync(read.sync,GL_SYNC_FLUSH_COMMANDS_BIT,0);
                if(status==GL_TIMEOUT_EXPIRED) return;
                pending.removeFirst();
                glDeleteSync(read.sync);
                byte[] copy=null;
                boolean mapped=false, completed=false;
                try {
                    if(status==GL_WAIT_FAILED) {
                        if(buffers[read.slot]!=0) glDeleteBuffers(buffers[read.slot]);
                        buffers[read.slot]=lengths[read.slot]=0;
                        continue;
                    }
                    glBindBuffer(GL_PIXEL_PACK_BUFFER,buffers[read.slot]);
                    ByteBuffer data=glMapBufferRange(GL_PIXEL_PACK_BUFFER,0,read.length,GL_MAP_READ_BIT);
                    if(data==null) continue;
                    mapped=true;
                    copy=read.recording.acquireFrameBuffer();
                    data.get(copy);
                    if(!glUnmapBuffer(GL_PIXEL_PACK_BUFFER)) {
                        mapped=false;
                        continue;
                    }
                    mapped=false;
                    applyMask(read.recording.settings,copy);
                    read.recording.completeCapture(read.index,copy);
                    copy=null;
                    completed=true;
                } finally {
                    if(mapped) glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
                    if(copy!=null) read.recording.recycleFrameBuffer(copy);
                    if(!completed) read.recording.completeCapture(-1,null);
                }
            }
        } finally { glBindBuffer(GL_PIXEL_PACK_BUFFER,saved); }
    }

    private static Area fit(Area from,int width,int height) {
        double scale=Math.min((double)width/from.width,(double)height/from.height);
        int w=Math.clamp((int)Math.round(from.width*scale),1,width);
        int h=Math.clamp((int)Math.round(from.height*scale),1,height);
        return new Area((width-w)/2,(height-h)/2,w,h);
    }

    private static void blit(Area from,Area to) {
        glBlitFramebuffer(from.x,from.y,from.right(),from.top(),to.x,to.y,to.right(),to.top(),GL_COLOR_BUFFER_BIT,GL_LINEAR);
    }

    private void prepare(int w,int h) {
        if (cropped==0) cropped=glGenFramebuffers();
        if (texture==0) texture=glGenTextures();
        if (cropWidth==w && cropHeight==h) return;
        glBindTexture(GL_TEXTURE_2D,texture);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,0L);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,cropped);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,texture,0);
        glDrawBuffer(GL_COLOR_ATTACHMENT0);
        if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("Recording framebuffer unavailable");
        cropWidth=w;
        cropHeight=h;
    }

    void close() {
        if (source!=0) glDeleteFramebuffers(source);
        if (cropped!=0) glDeleteFramebuffers(cropped);
        if (clean!=0) glDeleteFramebuffers(clean);
        if (texture!=0) glDeleteTextures(texture);
        if (cleanTexture!=0) glDeleteTextures(cleanTexture);
        for(Read read:pending) {
            glDeleteSync(read.sync);
            read.recording.completeCapture(-1,null);
        }
        pending.clear();
        for(int i=0;i<buffers.length;i++){
            if(buffers[i]!=0) glDeleteBuffers(buffers[i]);
            buffers[i]=lengths[i]=0;
        }
    }

    static void applyMask(Settings settings, byte[] data) {
        if (!settings.hasCorners()) return;
        int n=settings.resolution, rgb=settings.edge.rgb;
        byte r=(byte)(rgb>>>16),g=(byte)(rgb>>>8), b=(byte)rgb;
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

    private static void rect(java.nio.FloatBuffer c,int x,int y,int w,int h,float r,float g,float b) {
        glScissor(Math.max(0,x),Math.max(0,y),w,h);
        glClearBufferfv(GL_COLOR,0,c.put(0,r).put(1,g).put(2,b).put(3,1));
    }

    private static void timer(java.nio.FloatBuffer c,int t,int x,int y,int u) {
        int minutes=t/60, seconds=t%60;
        String m=minutes<10?"0"+minutes:Integer.toString(minutes);
        int off=x+5*u;
        rect(c,x-2*u,y-2*u,(24+6*m.length())*u,11*u,.035f,.035f,.05f);
        rect(c,x,y+2*u,3*u,3*u,.98f,.15f,.19f);
        for (int i=0;i<m.length();i++) {
            digit(c,off,y,u,m.charAt(i)-'0');
            off+=6*u;
        }
        white(c,off,y+2*u,u,u);
        white(c,off,y+4*u,u,u);
        digit(c,off+3*u,y,u,seconds/10);
        digit(c,off+9*u,y,u,seconds%10);
    }

    private static void digit(java.nio.FloatBuffer c,int x,int y,int u,int n) {
        int bits=SEGMENTS[n];
        if ((bits&1)!=0) white(c,x+u,y+6*u,3*u,u);
        if ((bits&2)!=0) white(c,x+4*u,y+4*u,u,2*u);
        if ((bits&4)!=0) white(c,x+4*u,y+u,u,2*u);
        if ((bits&8)!=0) white(c,x+u,y,3*u,u);
        if ((bits&16)!=0) white(c,x,y+u,u,2*u);
        if ((bits&32)!=0) white(c,x,y+4*u,u,2*u);
        if ((bits&64)!=0) white(c,x+u,y+3*u,3*u,u);
    }

    private static void white(java.nio.FloatBuffer c,int x,int y,int w,int h) { rect(c,x,y,w,h,1,1,1); }
}
