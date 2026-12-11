package io.github.rolano.videocircles;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

public final class Settings {
    enum Shape { ROUND, PIXEL, SQUARE, FULL }
    enum Edge { BLACK(0), GREEN(0x00ff00), BLUE(0x0000ff); final int rgb; Edge(int rgb) { this.rgb = rgb; } }

    Shape shape = Shape.FULL;
    Edge edge = Edge.BLACK;
    int resolution = 1080;
    int fps = 30;
    int kbps = 8000;
    boolean preview = true;
    boolean includeHud = true;
    boolean limit = false;
    int controlsVersion;
    double x = 1, y = 0, scale = .26;
    boolean game = true, voice = true, mic = true;

    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("video-circles.json");

    static Settings load() {
        try {
            if (Files.isRegularFile(FILE)) {
                Settings s = JSON.fromJson(Files.readString(FILE), Settings.class);
                if (s != null) { s.normalize(); return s; }
            }
        } catch (Exception e) { VideoCircles.LOG.warn("Could not load settings", e); }
        return new Settings();
    }

    void normalize() {
        if (shape == null) shape = Shape.FULL;
        if (edge == null) edge = Edge.BLACK;
        resolution = Math.clamp(resolution, 128, 1440) & ~1;
        fps = Math.clamp(fps, 10, 60);
        kbps = Math.clamp(kbps, 200, 20000);
        x = bound(x, 1, 0, 1);
        y = bound(y, 0, 0, 1);
        scale = bound(scale, .26, .12, .5);
    }

    private static double bound(double v, double def, double min, double max) {
        return Double.isFinite(v) ? Math.clamp(v, min, max) : def;
    }

    void save() {
        normalize();
        try {
            Files.createDirectories(FILE.getParent());
            Path temp = Files.createTempFile(FILE.getParent(), "video-circles", ".tmp");
            try {
                Files.writeString(temp, JSON.toJson(this));
                try {
                    Files.move(temp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    Files.move(temp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } finally { Files.deleteIfExists(temp); }
        } catch (Exception e) { VideoCircles.LOG.warn("Could not save settings", e); }
    }

    Settings copy() { return JSON.fromJson(JSON.toJson(this), Settings.class); }

    static int inset(Shape shape, int size, int row) {
        if (shape == Shape.SQUARE) return 0;
        if (shape == Shape.PIXEL) {
            int steps = 20;
            int y = Math.min(steps - 1, (int) ((row + .5) * steps / size));
            double dy = y + .5 - steps / 2.0;
            int x = (int) Math.round(steps / 2.0 - Math.sqrt((steps / 2.0) * (steps / 2.0) - dy * dy));
            return (int) Math.round((double) x * size / steps);
        }
        double dy = row + .5 - size / 2.0;
        return (int) Math.round(size / 2.0 - Math.sqrt((size / 2.0) * (size / 2.0) - dy * dy));
    }

    record Dimensions(int width,int height) {
        double aspect() { return (double)width/height; }
    }

    record PreviewBounds(int x,int y,int width,int height) {}

    Dimensions dimensions(int frameWidth,int frameHeight) {
        return dimensions(frameWidth,frameHeight,resolution);
    }

    Dimensions dimensions(int frameWidth,int frameHeight,int desiredSide) {
        int side=Math.clamp(desiredSide,128,1440)&~1;
        if (shape!=Shape.FULL) return new Dimensions(side,side);
        double aspect=frameAspect(frameWidth,frameHeight);
        double w=side*Math.max(1,aspect),h=side/Math.min(1,aspect);
        double scale=Math.min(1,3840/Math.max(w,h));
        return new Dimensions(even(w*scale),even(h*scale));
    }

    static double frameAspect(int w,int h) { return w>0 && h>0 ? (double)w/h : 16.0/9; }

    private static int even(double n) { return Math.clamp((int)Math.round(n/2)*2,2,3840); }

    PreviewBounds previewBounds(int width,int height,double aspect) {
        int mx=marginX(width),my=marginY(height);
        int shortSide=Math.max(1,(int)(Math.min(width,height)*scale));
        double w=shortSide*Math.max(1,aspect),h=shortSide/Math.min(1,aspect);
        double fit=Math.min(1,Math.min(Math.max(1,width-2*mx)/w,Math.max(1,height-2*my)/h));
        int previewW=Math.max(1,(int)Math.round(w*fit)),previewH=Math.max(1,(int)Math.round(h*fit));
        return new PreviewBounds(mx+(int)(x*Math.max(0,width-previewW-2*mx)),my+(int)(y*Math.max(0,height-previewH-2*my)),previewW,previewH);
    }

    static int marginX(int w) { return Math.max(1,w/64); }
    static int marginY(int h) { return Math.max(1,h/55); }

    boolean hasCorners() { return shape==Shape.ROUND || shape==Shape.PIXEL; }
}
