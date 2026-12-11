package io.github.rolano.videocircles;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import org.lwjgl.system.MemoryUtil;

final class PlaybackSession implements AutoCloseable {
    private static final long NONE = -1;
    private static final int PCM_SIZE = 4096;
    private static final long SLEEP = 3_000_000;
    private final Object frameLock = new Object();
    private final AtomicLong seek = new AtomicLong(NONE);
    private final Path path;
    private final CompletableFuture<Void> released = new CompletableFuture<>();
    private final Thread worker;
    private volatile long duration;
    private volatile long position;
    private volatile boolean paused;
    private volatile boolean ended;
    private volatile boolean ready;
    private volatile boolean failed;
    private volatile boolean audioUnavailable;
    private volatile boolean closed;
    private volatile float volume = 1;
    private ByteBuffer frame;
    private int width;
    private int height;
    private long serial;

    PlaybackSession(Path path, boolean paused) {
        this.path = path;
        this.paused = paused;
        worker = Thread.ofVirtual().name("video-clips-player").start(this::play);
    }

    long duration() { return duration; }
    long position() { return position; }
    boolean paused() { return paused; }
    boolean ended() { return ended; }
    boolean ready() { return ready; }
    boolean failed() { return failed; }
    boolean audioUnavailable() { return audioUnavailable; }

    CompletableFuture<Void> released() { return released; }

    void volume(float value) { volume = Math.max(0, Math.min(1, value)); }

    void seek(long value) {
        if (!ready || failed) return;
        seek.set(Math.max(0, Math.min(value, Math.max(0, duration - 1))));
        LockSupport.unpark(worker);
    }

    void togglePause() {
        if (!ready || failed) return;
        if (ended) {
            seek(0);
            paused = false;
        } else paused = !paused;
        LockSupport.unpark(worker);
    }

    record FrameInfo(int width, int height, long serial) {}

    FrameInfo frameInfo() {
        synchronized (frameLock) {
            return frame == null ? null : new FrameInfo(width, height, serial);
        }
    }

    long copyFrame(long seen, long destination) {
        synchronized (frameLock) {
            if (frame == null || serial == seen) return seen;
            MemoryUtil.memCopy(MemoryUtil.memAddress(frame), destination, frame.capacity());
            return serial;
        }
    }

    @Override public void close() {
        closed = true;
        LockSupport.unpark(worker);
    }

    private SourceDataLine output(int rate) {
        if (rate <= 0) return null;
        var format = new AudioFormat(rate, 16, 2, true, false);
        SourceDataLine line = null;
        try {
            line = AudioSystem.getSourceDataLine(format);
            line.open(format, Math.max(PCM_SIZE * 3, rate * 4 / 15));
            return line;
        } catch (IllegalArgumentException | LineUnavailableException | SecurityException e) {
            if (line != null) line.close();
            audioUnavailable = true;
            VideoCircles.LOG.debug("No video audio output line", e);
            return null;
        }
    }

    private void play() {
        ByteBuffer decoding = null;
        ByteBuffer pcm = null;
        SourceDataLine line = null;
        try (NativePlayback decoder = NativePlayback.open(path)) {
            int w = decoder.width(), h = decoder.height();
            if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || (long) w * h > 33_554_432) throw new IOException("Invalid video dimensions");
            int bytes = w * h * 4;
            if (closed) return;
            duration = Math.max(0, decoder.durationMicros());
            decoding = MemoryUtil.memAlloc(bytes);
            line = output(decoder.sampleRate());
            if (line != null) pcm = MemoryUtil.memAlloc(PCM_SIZE);
            byte[] audio = new byte[PCM_SIZE];
            long pts = decoder.nextVideo(decoding);
            if (pts < 0) throw new IOException("Recording contains no video frames");
            synchronized (frameLock) {
                width = w;
                height = h;
                frame = MemoryUtil.memAlloc(bytes);
                publish(decoding);
            }
            ready = true;
            long clockStart = System.nanoTime();
            long clockOffset = Math.max(0, pts);
            position = clockOffset;
            pts = decoder.nextVideo(decoding);
            boolean audioEnd = line == null;
            boolean busyPause = paused;
            if (line != null && !paused) line.start();
            while (!closed) {
                long requested = seek.getAndSet(NONE);
                if (requested >= 0) {
                    if (line != null) {
                        line.stop();
                        line.flush();
                    }
                    decoder.seek(requested);
                    pts = decoder.nextVideo(decoding);
                    if (pts >= 0) {
                        publish(decoding);
                        pts = decoder.nextVideo(decoding);
                    } else if (recoverLastFrame(decoder, decoding, requested)) {
                        decoder.seek(requested);
                    }
                    position = requested;
                    clockOffset = requested;
                    clockStart = System.nanoTime();
                    busyPause = paused;
                    audioEnd = line == null;
                    ended = false;
                    if (line != null && !paused) line.start();
                }
                if (closed) break;
                if (paused || ended) {
                    if (!busyPause && !ended) {
                        position = displayPosition(clock(clockOffset, clockStart));
                        if (line != null) line.stop();
                    }
                    busyPause = true;
                    LockSupport.parkNanos(SLEEP);
                    continue;
                }
                if (busyPause) {
                    clockOffset = position;
                    clockStart = System.nanoTime();
                    busyPause = false;
                    if (line != null) line.start();
                }
                long now = clock(clockOffset, clockStart);
                position = displayPosition(now);
                if (!audioEnd && line.available() >= PCM_SIZE) {
                    int samples = decoder.nextAudio(pcm);
                    if (samples < 0 || samples > PCM_SIZE / 4) throw new IOException("Invalid audio chunk");
                    if (samples == 0) audioEnd = true;
                    else {
                        pcm.get(0, audio, 0, samples * 4);
                        applyVolume(audio, samples * 4, volume);
                        line.write(audio, 0, samples * 4);
                    }
                }
                if (pts >= 0 && pts <= now) {
                    publish(decoding);
                    pts = decoder.nextVideo(decoding);
                } else if (pts < 0 && audioEnd && (duration == 0 || now >= duration)
                    && (line == null || line.available() >= line.getBufferSize())) {
                    if (line != null) line.stop();
                    ended = true;
                } else {
                    LockSupport.parkNanos(SLEEP);
                }
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            if (!closed) {
                failed = true;
                VideoCircles.LOG.warn("Could not play recording", e);
            }
        } finally {
            try {
                if (line != null) {
                    line.stop();
                    line.flush();
                    line.close();
                }
            } finally {
                if (pcm != null) MemoryUtil.memFree(pcm);
                if (decoding != null) MemoryUtil.memFree(decoding);
                while (!closed && ready && failed) LockSupport.parkNanos(100_000_000);
                synchronized (frameLock) {
                    if (frame != null) {
                        MemoryUtil.memFree(frame);
                        frame = null;
                    }
                }
                released.complete(null);
            }
        }
    }

    private boolean recoverLastFrame(NativePlayback decoder, ByteBuffer decoding, long requested) throws IOException {
        for (long step = 100_000; !closed; ) {
            long back = Math.max(0, requested - step);
            decoder.seek(back);
            if (decoder.nextVideo(decoding) >= 0) {
                publish(decoding);
                while (!closed && decoder.nextVideo(decoding) >= 0) publish(decoding);
                return true;
            }
            if (back == 0) return false;
            step = Math.min(requested, step > Long.MAX_VALUE / 2 ? requested : step * 2);
        }
        return false;
    }

    private long clock(long offset, long base) {
        return offset + (System.nanoTime() - base) / 1000;
    }

    private long displayPosition(long time) {
        return duration > 0 ? Math.min(time, duration) : time;
    }

    private void publish(ByteBuffer decoding) {
        synchronized (frameLock) {
            MemoryUtil.memCopy(MemoryUtil.memAddress(decoding), MemoryUtil.memAddress(frame), frame.capacity());
            serial++;
        }
    }

    private static void applyVolume(byte[] data, int bytes, float volume) {
        if (volume >= 0.999f) return;
        for (int i = 0; i < bytes; i += 2) {
            short sample = (short) ((data[i] & 255) | ((data[i + 1] & 255) << 8));
            int scaled = Math.round(sample * volume);
            data[i] = (byte) scaled;
            data[i + 1] = (byte) (scaled >> 8);
        }
    }
}
