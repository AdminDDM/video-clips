package io.github.rolano.videocircles;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

final class NativeEncoder implements AutoCloseable {
    private static volatile boolean loaded;
    private long handle;

    NativeEncoder(Path output, Settings options, Settings.Dimensions size, boolean audio) throws IOException {
        load(output.getParent().getParent().getParent().resolve("config").resolve("video-circles-native"));
        handle=open0(output.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8),size.width(),size.height(),options.fps,options.kbps,audio);
        if (handle==0) throw new IOException("Unable to open the video encoder");
    }

    private static String platform() {
        String system=System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch=System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        if (!arch.equals("amd64") && !arch.equals("x86_64")) return "";
        if (system.startsWith("windows")) return "windows-x86_64";
        if (system.startsWith("linux")) return "linux-x86_64";
        return "";
    }

    static boolean supported() {
        String p=platform();
        return !p.isEmpty() && NativeEncoder.class.getResource("/native/"+p+"/sha256.properties")!=null;
    }

    static synchronized void load(Path store) throws IOException {
        if (loaded) return;
        String p=platform();
        if (p.isEmpty()) throw new IOException("Unsupported encoder platform");
        String prefix="/native/"+p+"/";
        Properties sums=new Properties();
        try (InputStream stream=NativeEncoder.class.getResourceAsStream(prefix+"sha256.properties")) {
            if (stream==null) throw new IOException("Missing embedded encoder");
            sums.load(stream);
        }
        List<String> libraries=p.startsWith("windows") ? List.of("videocircles.dll")
                : List.of("libvideocircles.so");
        String revision=sums.getProperty(libraries.getLast());
        if (revision==null || !revision.matches("[a-f0-9]{64}")) throw new IOException("Missing encoder checksum");
        Path dir=store.resolve(p).resolve(revision.substring(0,20)).toAbsolutePath();
        Files.createDirectories(dir);
        for (String file:libraries) {
            String checksum=sums.getProperty(file);
            if (checksum==null || !checksum.matches("[a-f0-9]{64}")) throw new IOException("Missing native library checksum");
            Path target=dir.resolve(file);
            if (!Files.isRegularFile(target) || !checksum.equals(sha(target))) {
                Path temp=Files.createTempFile(dir,"library-",".tmp");
                try (InputStream stream=NativeEncoder.class.getResourceAsStream(prefix+file)) {
                    if(stream==null) throw new IOException("Missing native library "+file);
                    Files.copy(stream,temp,StandardCopyOption.REPLACE_EXISTING);
                    if(!checksum.equals(sha(temp))) throw new IOException("Invalid native library "+file);
                    try {
                        Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                        Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally { Files.deleteIfExists(temp); }
            }
        }
        try {
            for (String file:libraries) System.load(dir.resolve(file).toString());
            loaded=true;
        } catch (LinkageError error) { throw new IOException("Could not load embedded video encoder",error); }
    }

    private static String sha(Path f) throws IOException {
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            try (var stream=new DigestInputStream(Files.newInputStream(f),digest)) { stream.transferTo(java.io.OutputStream.nullOutputStream()); }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    void video(byte[] frame) throws IOException { video0(handle,frame); }
    void audio(short[] pcm,int samples) throws IOException { audio0(handle,pcm,samples); }
    int block() { return block0(handle); }
    void finish() throws IOException { finish0(handle); }

    @Override public void close() {
        if (handle!=0) { close0(handle);handle=0; }
    }

    private static native long open0(byte[] filename,int width,int height,int fps,int bitrate,boolean sound) throws IOException;
    private static native void video0(long handle,byte[] rgb) throws IOException;
    private static native void audio0(long handle,short[] pcm,int samples) throws IOException;
    private static native int block0(long handle);
    private static native void finish0(long handle) throws IOException;
    private static native void close0(long handle);
}
