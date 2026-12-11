package io.github.rolano.videocircles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

final class Recording {
    static final int RATE = 48000;
    static final long LIMIT = 60_000_000_000L;
    static final UUID GAME = new UUID(0, 1), MIC = new UUID(0, 2);
    private static final int BUFFER=RATE*12;
    private static final int AUDIO_DELAY=RATE/4;
    private final Map<UUID,Long> ends=new HashMap<>();
    private long audioRead;
    private final int[] pcm;
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");
    final Settings settings;
    final Settings.Dimensions size;
    final long start = System.nanoTime();
    private final Path folder;
    private final Consumer<Path> finished;
    private final Consumer<String> failed;
    private final Object frameLock = new Object();
    private Frame pending;
    private volatile long stopped;
    private volatile Thread worker;
    int lastCapture = -1;

    private record Frame(int index, byte[] rgb) {}

    Recording(Path folder, Settings settings, Settings.Dimensions size, Consumer<Path> finished, Consumer<String> failed) {
        this.folder = folder;
        this.settings = settings;
        this.size = size;
        this.finished = finished;
        this.failed = failed;
        pcm = settings.game || settings.voice || settings.mic ? new int[BUFFER*2] : null;
    }

    void run() {
        worker = new Thread(this::encode, "Video Clips encoder");
        worker.setDaemon(true);
        worker.start();
    }

    void stop(long now) {
        synchronized (frameLock) {
            if (stopped == 0) stopped = Math.max(start+1,settings.limit?Math.min(start+LIMIT,now):now);
            frameLock.notifyAll();
        }
    }

    void await(long millis) {
        Thread t = worker;
        if (t == null) return;
        try { t.join(millis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (t.isAlive()) t.interrupt();
    }

    boolean limitReached(long now) { return settings.limit && now-start>=LIMIT; }

    int frameIndex(long now) {
        long frames=Math.max(0,now-start)*settings.fps/1_000_000_000L;
        return (int)Math.min(settings.limit?60L*settings.fps-1:Integer.MAX_VALUE-1,frames);
    }

    void frame(int index, byte[] rgb) {
        synchronized (frameLock) {
            if (stopped != 0) return;
            pending = new Frame(index, rgb);
            frameLock.notifyAll();
        }
    }

    synchronized void audio(UUID key, short[] samples, int channels, long time, double gain) {
        if (stopped != 0 || pcm == null || samples == null || samples.length < channels || gain <= 0 || !Double.isFinite(gain)) return;
        int n=samples.length/channels;
        long elapsed=Math.max(0,time-start);
        long pos=elapsed/1_000_000_000L*RATE+(elapsed%1_000_000_000L)*RATE/1_000_000_000L;
        Long end=ends.get(key);
        if (end!=null && Math.abs(pos-end)<=RATE/18) pos=end;
        ends.put(key,pos+n);
        if (ends.size()>256) ends.values().removeIf(t->t<audioRead);
        int from=(int)Math.clamp(audioRead-pos,0,n);
        int to=(int)Math.clamp(audioRead+BUFFER-pos,0,n);
        for (int i=from;i<to;i++) {
            int at=(int)((pos+i)%BUFFER)*2;
            pcm[at]+=(int)(samples[i*channels]*gain);
            pcm[at+1]+=(int)(samples[i*channels+channels-1]*gain);
        }
    }

    private synchronized void takeAudio(short[] out,int n) {
        for (int i=0;i<n;i++) {
            int at=(int)((audioRead+i)%BUFFER)*2;
            out[i*2]=(short)Math.clamp(pcm[at],-32768,32767);
            out[i*2+1]=(short)Math.clamp(pcm[at+1],-32768,32767);
            pcm[at]=pcm[at+1]=0;
        }
        audioRead+=n;
    }

    private void writeAudio(NativeEncoder encoder,short[] buffer,int frames,boolean finish) throws IOException {
        if (buffer==null) return;
        int block=buffer.length/2;
        long target=(long)frames*RATE/settings.fps-(finish?0:AUDIO_DELAY);
        while (target-audioRead>=block || (finish && target>audioRead)) {
            int n=(int)Math.min(block,target-audioRead);
            takeAudio(buffer,n);
            encoder.audio(buffer,n);
        }
    }

    private void encode() {
        Path staging=null;
        try {
            Files.createDirectories(folder);
            staging=Files.createTempDirectory(folder,".recording-");
            Path video=staging.resolve("video.mp4");
            int count=0;
            byte[] last=null;
            try (NativeEncoder encoder=new NativeEncoder(video,settings,size,pcm!=null)) {
                int block=encoder.block();
                if (pcm!=null && block<1) throw new IOException("Invalid audio encoder block size");
                short[] audioBlock=pcm==null?null:new short[block*2];
                while (true) {
                    Frame frame;
                    long end;
                    synchronized (frameLock) {
                        while (pending==null && stopped==0) frameLock.wait(250);
                        frame=pending;
                        pending=null;
                        end=stopped;
                    }
                    if (frame!=null) {
                        byte[] fill=last==null?frame.rgb:last;
                        while (count<frame.index) { encoder.video(fill); writeAudio(encoder,audioBlock,++count,false); }
                        encoder.video(frame.rgb);
                        writeAudio(encoder,audioBlock,++count,false);
                        last=frame.rgb;
                    }
                    if (end!=0) {
                        int target=Math.max(1,(int)Math.ceil((end-start)*settings.fps/1e9));
                        if (settings.limit) target=Math.min(60*settings.fps,target);
                        while (last!=null && count<target) { encoder.video(last); writeAudio(encoder,audioBlock,++count,false); }
                        break;
                    }
                }
                if (count==0) { failed.accept("empty"); return; }
                writeAudio(encoder,audioBlock,count,true);
                encoder.finish();
            }
            Path result=folder.resolve(NAME.format(LocalDateTime.now())+"-"+UUID.randomUUID().toString().substring(0,6)+".mp4");
            try {
                Files.move(video,result,StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(video,result);
            }
            finished.accept(result);
        } catch (Exception e) {
            VideoCircles.LOG.error("Video Clips recording failed",e);
            failed.accept("encode");
        } finally {
            if (staging!=null) {
                try (var files=Files.list(staging)) {
                    for (Path f:files.toList()) Files.deleteIfExists(f);
                    Files.deleteIfExists(staging);
                } catch (IOException e) { VideoCircles.LOG.warn("Could not remove temporary recording files",e); }
            }
        }
    }
}
