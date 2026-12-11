package io.github.rolano.videocircles;

import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class VideoCircles implements ClientModInitializer {
    static final Logger LOG=LoggerFactory.getLogger("video_circles");
    private static final Capture CAPTURE = new Capture();
    private static final List<Recording> closing = new ArrayList<>();
    private static final SystemToast.SystemToastId NOTICE = new SystemToast.SystemToastId();
    private static KeyMapping record, menu, gallery;
    static Settings settings;
    private static volatile Recording active;

    @Override public void onInitializeClient() {
        settings = Settings.load();
        var category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("video_circles","controls"));
        record = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.video_circles.record", InputConstants.getKey("key.keyboard.x").getValue(),category));
        menu = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.video_circles.settings",InputConstants.getKey("key.keyboard.f8").getValue(),category));
        gallery = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.video_circles.gallery", InputConstants.UNKNOWN.getValue(),category));
        SavedVideos.register();
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
            CAPTURE.close();
            stop();
            for (Recording r : List.copyOf(closing)) r.await(12000);
        });
    }

    private void tick(Minecraft mc) {
        migrateControls(mc);
        Recording current = active;
        if (current != null && (mc.level == null || current.limitReached(System.nanoTime()))) stop();
        while (record.consumeClick()) {
            if (inGame(mc)) toggleRecording(mc);
        }
        while (menu.consumeClick()) {
            if (mc.gui.screen() instanceof OptionsScreen options) options.onClose();
            else if (inGame(mc)) mc.gui.setScreen(new OptionsScreen(mc.gui.screen()));
        }
        while (gallery.consumeClick()) {
            if (canOpenGallery(mc)) openGallery(mc);
        }
    }

    private static boolean inGame(Minecraft mc) {
        return mc.level!=null && mc.gui.overlay()==null &&
                (mc.gui.screen()==null || mc.gui.screen() instanceof PauseScreen pause && !pause.showsPauseMenu());
    }

    private static boolean canOpenGallery(Minecraft mc) {
        return inGame(mc) || mc.gui.screen() instanceof OptionsScreen;
    }

    private static void openGallery(Minecraft mc) {
        if (mc.gui.screen() instanceof OptionsScreen options) options.openGallery();
        else mc.gui.setScreen(new GalleryScreen(mc.gui.screen()));
    }

    private static void toggleRecording(Minecraft mc) {
        if (active!=null) stop();
        else start(mc);
    }

    public static boolean handleKey(Minecraft mc,KeyEvent event,int action) {
        if (menu==null || action==InputConstants.RELEASE) return false;
        if (menu.matches(event)) {
            if (mc.gui.screen() instanceof OptionsScreen options) {
                if (action==InputConstants.PRESS) options.onClose();
                return true;
            }
            if (inGame(mc)) {
                if (action==InputConstants.PRESS) mc.gui.setScreen(new OptionsScreen(mc.gui.screen()));
                return true;
            }
        }
        if (!gallery.isUnbound() && gallery.matches(event) && canOpenGallery(mc)) {
            if (action==InputConstants.PRESS) openGallery(mc);
            return true;
        }
        if (record.matches(event) && inGame(mc)) {
            if (action==InputConstants.PRESS) toggleRecording(mc);
            return true;
        }
        return false;
    }

    static boolean menuMouse(MouseButtonEvent event) { return menu!=null && menu.matchesMouse(event); }

    private static void migrateControls(Minecraft mc) {
        if (settings.controlsVersion>=1) return;
        try {
            Path options=FabricLoader.getInstance().getGameDir().resolve("options.txt");
            boolean changed=false;
            if (Files.isRegularFile(options)) {
                for (String line:Files.readAllLines(options)) {
                    if (line.equals("key_key.video_circles.record:key.keyboard.f8")) {
                        record.setKey(record.getDefaultKey());
                        changed=true;
                    } else if (line.equals("key_key.video_circles.settings:key.keyboard.f7")) {
                        menu.setKey(menu.getDefaultKey());
                        changed=true;
                    } else if (line.startsWith("key_key.video_circles.folder:")) {
                        changed=true;
                    }
                }
            }
            if (changed) {
                KeyMapping.resetMapping();
                mc.options.save();
            }
        } catch (Exception e) { LOG.warn("Could not migrate video controls",e); }
        settings.controlsVersion=1;
        settings.save();
    }

    static double previewAspect(Minecraft mc) {
        Recording r=active;
        if (r!=null) return r.size.aspect();
        if (settings.shape!=Settings.Shape.FULL) return 1;
        var target=mc.gameRenderer.mainRenderTarget();
        return Settings.frameAspect(target.width,target.height);
    }

    private static void start(Minecraft mc) {
        if (closing.size() >= 3) { note(mc,"busy"); return; }
        if (!NativeEncoder.supported()) { note(mc,"unsupported"); return; }
        if (settings.game && !GameAudio.available()) note(mc,"audio_unavailable");
        Recording[] pointer=new Recording[1];
        var target=mc.gameRenderer.mainRenderTarget();
        Recording r=new Recording(folder(),settings.copy(),settings.dimensions(target.width,target.height),
                p->mc.execute(()->{
                    closing.remove(pointer[0]);
                    SavedVideos.notifySaved(mc,p);
                }),err->mc.execute(()->{
                    if(active==pointer[0]) active=null;
                    closing.remove(pointer[0]);
                    note(mc,err);
                }));
        pointer[0]=r;
        active=r;
        r.run();
    }

    private static void stop() {
        Recording r=active;
        if (r==null) return;
        active=null;
        closing.add(r);
        r.stop(System.nanoTime());
    }

    public static void beforeGui(Minecraft mc) {
        if (settings==null) return;
        Recording r=active;
        if (r==null && !(mc.gui.screen() instanceof PreviewScreen)) return;
        if ((r==null?settings:r.settings).includeHud) return;
        try { CAPTURE.capture(mc,r,settings,System.nanoTime(),false); }
        catch (RuntimeException e) {
            LOG.error("Could not capture video frame",e);
            if (r!=null) stop();
        }
    }

    public static void onFrame(Minecraft mc) {
        if (settings==null) return;
        long now=System.nanoTime();
        Recording r=active;
        if (r!=null && r.limitReached(now)) { stop(); r=null; }
        boolean editor=mc.gui.screen() instanceof PreviewScreen;
        if (r==null && !editor) return;
        try {
            CAPTURE.capture(mc,r,settings,now,true);
            CAPTURE.draw(mc,r,settings,now,editor);
        }
        catch (RuntimeException e) {
            LOG.error("Could not capture video frame",e);
            if (r!=null) stop();
        }
    }

    public static boolean listens(boolean self) {
        Recording r=active;
        return r!=null && (self ? r.settings.mic : r.settings.voice);
    }

    public static void voice(UUID channel, short[] samples, boolean self, int channels, double gain) {
        Recording r=active;
        if (r!=null && (self ? r.settings.mic : r.settings.voice)) r.audio(self ? Recording.MIC : channel,samples,channels,System.nanoTime(),gain);
    }

    public static void gameAudio(short[] samples,long time) {
        Recording r=active;
        if (r!=null && r.settings.game) r.audio(Recording.GAME,samples,2,time,1);
    }

    static Path folder() { return FabricLoader.getInstance().getGameDir().resolve("videos").toAbsolutePath(); }

    static Path legacyFolder() { return FabricLoader.getInstance().getGameDir().resolve("video-circles").toAbsolutePath(); }

    static void openFolder(Minecraft mc) {
        try {
            java.nio.file.Files.createDirectories(folder());
            java.awt.Desktop.getDesktop().open(folder().toFile());
        } catch (Exception e) { note(mc,"folder_error"); }
    }

    static net.minecraft.network.chat.MutableComponent tr(String id,Object... args) { return Component.translatable("video_circles."+id,args); }

    static void note(Minecraft mc,String id,Object... args) {
        SystemToast.addOrUpdate(mc.gui.toastManager(),NOTICE,tr("title"),tr(id,args));
    }
}
