package io.github.rolano.videocircles;

import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;
import org.lwjgl.system.MemoryStack;
import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.ALC10.*;
import static org.lwjgl.openal.EXTThreadLocalContext.*;
import static org.lwjgl.openal.SOFTLoopback.*;

public final class GameAudio {
    private static final ConcurrentHashMap<Long,GameAudio> DEVICES=new ConcurrentHashMap<>();
    private static final int RATE=48000, FRAMES=480;
    private static final long PERIOD=10_000_000L;
    private final long outputDevice, outputContext, loopDevice, loopContext;
    private final CountDownLatch ready=new CountDownLatch(1);
    private volatile boolean live=true, initialized;
    private Thread thread;

    private GameAudio(long od,long oc,long ld,long lc) {
        outputDevice=od;
        outputContext=oc;
        loopDevice=ld;
        loopContext=lc;
    }

    public static long create(long device,IntBuffer attrs) {
        long output=alcCreateContext(device,attrs);
        if (output==0) return 0;
        long loop=0, context=0;
        GameAudio bridge=null;
        try (MemoryStack mem=MemoryStack.stackPush()) {
            var caps=ALC.createCapabilities(device);
            if (!caps.ALC_EXT_thread_local_context || !caps.ALC_SOFT_loopback) return output;
            loop=alcLoopbackOpenDeviceSOFT((CharSequence)null);
            if (loop==0) return output;
            context=alcCreateContext(loop,mem.ints(ALC_FORMAT_CHANNELS_SOFT,ALC_STEREO_SOFT,ALC_FORMAT_TYPE_SOFT,ALC_SHORT_SOFT,ALC_FREQUENCY,RATE,0));
            if (context==0) return output;
            bridge=new GameAudio(device,output,loop,context);
            bridge.start();
            if (!bridge.ready.await(2,TimeUnit.SECONDS) || !bridge.initialized) return output;
            DEVICES.put(context,bridge);
            long installed=context;
            context=loop=0;
            return installed;
        } catch (Exception | LinkageError e) {
            VideoCircles.LOG.warn("Game audio capture unavailable",e);
            return output;
        } finally {
            if (context!=0) {
                if (bridge!=null) bridge.closePump();
                alcDestroyContext(context);
            }
            if (loop!=0) alcCloseDevice(loop);
        }
    }

    public static void destroy(long context) {
        GameAudio bridge=DEVICES.remove(context);
        if (bridge==null) { alcDestroyContext(context); return; }
        bridge.closePump();
        if (alcGetCurrentContext()==context) alcMakeContextCurrent(0);
        alcDestroyContext(context);
        alcCloseDevice(bridge.loopDevice);
        alcDestroyContext(bridge.outputContext);
    }

    public static boolean available() { return !DEVICES.isEmpty(); }

    private void start() {
        thread=new Thread(this::pump,"Video Clips game audio");
        thread.setDaemon(true);
        thread.start();
    }

    private void closePump() {
        live=false;
        if (thread!=null) {
            thread.interrupt();
            try { thread.join(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private void pump() {
        int source=0;
        int[] buffers=new int[6];
        try {
            if (!alcSetThreadContext(outputContext)) return;
            AL.createCapabilities(ALC.createCapabilities(outputDevice));
            source=alGenSources();
            if (source==0 || alGetError()!=AL_NO_ERROR) return;
            alSourcei(source,AL_SOURCE_RELATIVE,AL_TRUE);
            alSourcef(source,AL_ROLLOFF_FACTOR,0);
            ArrayDeque<Integer> free=new ArrayDeque<>();
            for (int i=0;i<buffers.length;i++) {
                buffers[i]=alGenBuffers();
                if (buffers[i]==0) return;
                free.add(buffers[i]);
            }
            initialized=true;
            ready.countDown();
            short[] samples=new short[FRAMES*2];
            long next=System.nanoTime();
            while (live) {
                long t=System.nanoTime();
                if (t<next) { LockSupport.parkNanos(next-t); continue; }
                if (t-next>8*PERIOD) next=t;
                alcRenderSamplesSOFT(loopDevice,samples,FRAMES);
                VideoCircles.gameAudio(samples,next);
                int done=alGetSourcei(source,AL_BUFFERS_PROCESSED);
                while (done-->0) free.add(alSourceUnqueueBuffers(source));
                if (!free.isEmpty()) {
                    int b=free.remove();
                    alBufferData(b,AL_FORMAT_STEREO16,samples,RATE);
                    alSourceQueueBuffers(source,b);
                    if (alGetSourcei(source,AL_SOURCE_STATE)!=AL_PLAYING && alGetSourcei(source,AL_BUFFERS_QUEUED)>=2) alSourcePlay(source);
                }
                next+=PERIOD;
            }
        } catch (Exception | LinkageError e) {
            VideoCircles.LOG.warn("Game audio capture pump stopped",e);
        } finally {
            ready.countDown();
            if(source!=0) {
                alSourceStop(source);
                alDeleteSources(source);
            }
            for (int id:buffers) if(id!=0) alDeleteBuffers(id);
            AL.setCurrentThread(null);
            alcSetThreadContext(0);
        }
    }
}
