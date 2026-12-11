package io.github.rolano.videocircles;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

public final class NativePlayback implements AutoCloseable {
    private long handle;
    private final int width, height, sampleRate;
    private final long durationMicros;

    public static NativePlayback open(Path file) throws IOException {
        return open(file,FabricLoader.getInstance().getGameDir().resolve("config").resolve("video-circles-native"));
    }

    static NativePlayback open(Path file,Path nativeStore) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException("Video file does not exist");
        NativeEncoder.load(nativeStore);
        long[] metadata=new long[4];
        long ptr=open0(file.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8),metadata);
        if (ptr==0) throw new IOException("Could not open video");
        return new NativePlayback(ptr,metadata);
    }

    private NativePlayback(long handle,long[] metadata) {
        this.handle=handle;
        width=(int)metadata[0];
        height=(int)metadata[1];
        durationMicros=metadata[2];
        sampleRate=(int)metadata[3];
    }

    public int width() { return width; }
    public int height() { return height; }
    public long durationMicros() { return durationMicros; }
    public int sampleRate() { return sampleRate; }

    public synchronized void seek(long micros) throws IOException {
        seek0(requireOpen(),Math.clamp(micros,0,durationMicros));
    }

    public synchronized long nextVideo(ByteBuffer rgba) throws IOException {
        if (!rgba.isDirect() || rgba.isReadOnly() || rgba.capacity()<width*height*4)
            throw new IllegalArgumentException("Video buffer must be writable, direct, and large enough for a frame");
        return video0(requireOpen(),rgba);
    }

    public synchronized int nextAudio(ByteBuffer pcm) throws IOException {
        if (!pcm.isDirect() || pcm.isReadOnly() || pcm.capacity()<4)
            throw new IllegalArgumentException("Audio buffer must be writable, direct, and large enough for a sample");
        return audio0(requireOpen(),pcm);
    }

    private long requireOpen() throws IOException {
        if (handle==0) throw new IOException("Video player is closed");
        return handle;
    }

    @Override public synchronized void close() {
        if (handle!=0) {
            close0(handle);
            handle=0;
        }
    }

    private static native long open0(byte[] filename,long[] metadata) throws IOException;
    private static native void seek0(long handle,long timestamp) throws IOException;
    private static native long video0(long handle,ByteBuffer target) throws IOException;
    private static native int audio0(long handle,ByteBuffer target) throws IOException;
    private static native void close0(long handle);
}
