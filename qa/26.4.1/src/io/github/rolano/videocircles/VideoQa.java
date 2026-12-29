package io.github.rolano.videocircles;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import java.lang.reflect.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.system.MemoryUtil;

/** Test-only mod. The shipping Video Clips JAR is loaded unchanged. */
public final class VideoQa {
    private static final boolean WITH_VOICE=FabricLoader.getInstance().isModLoaded("voicechat");
    private static final int X=InputConstants.getKey("key.keyboard.x").getValue(), F8=InputConstants.getKey("key.keyboard.f8").getValue();
    private static final List<Path> clips=new ArrayList<>();
    private static final List<Settings.Shape> shapes=List.of(Settings.Shape.FULL,Settings.Shape.SQUARE,Settings.Shape.ROUND,Settings.Shape.PIXEL);
    private static int phase,ticks,stepTicks,index;
    private static long started, phaseStart=System.nanoTime();
    private static Settings.Dimensions expected;
    private static Settings.Shape shape;
    private static Set<Path> prior=Set.of();
    private static PlayerScreen gallery;
    private static Path selected, collision, renamed;
    private static long serialBefore,pausedAt,shotCount;
    private static PlaybackSession session;
    private static boolean ended;
    private static float yaw, pitch;
    private static final List<String> report=new ArrayList<>();

    private static void log(String s){System.out.println("CLIP-QA: "+s);}
    private static void require(boolean good,String message){if(!good)throw new AssertionError(message);}
    private static void next(int p){phase=p;stepTicks=0;phaseStart=System.nanoTime();log("phase="+phase);}
    private static long since(){return (System.nanoTime()-phaseStart)/1_000_000L;}
    private static Object field(Object o,String n) throws Exception {
        for(Class<?> c=o instanceof Class<?> k?k:o.getClass();c!=null;c=c.getSuperclass()){
            try{Field f=c.getDeclaredField(n);f.setAccessible(true);return f.get(o instanceof Class<?>?null:o);}
            catch(NoSuchFieldException ignored){}
        }
        throw new NoSuchFieldException(n);
    }
    private static Object method(Object o,String n,Object... args) throws Exception{
        for(Class<?> c=o.getClass();c!=null;c=c.getSuperclass())for(Method m:c.getDeclaredMethods()){
            if(!m.getName().equals(n)||m.getParameterCount()!=args.length)continue;
            try{m.setAccessible(true);return m.invoke(o,args);}catch(IllegalArgumentException ignored){}
        }
        throw new NoSuchMethodException(o.getClass()+"."+n);
    }
    private static void key(Minecraft mc,int code) throws Exception{
        Object handler=field(mc,"keyboardHandler");
        KeyEvent e=new KeyEvent(code,0,0,false);
        method(handler,"keyPress",mc.getWindow().handle(),InputConstants.PRESS,e);
        method(handler,"keyPress",mc.getWindow().handle(),InputConstants.RELEASE,e);
    }
    private static void press(Button b) throws Exception{
        require(b!=null && b.active,"button unavailable");
        for(Method m:b.getClass().getMethods()){
            if(!m.getName().equals("onPress"))continue;
            if(m.getParameterCount()==0){m.invoke(b);return;}
            if(m.getParameterCount()==1){m.invoke(b,new Object[]{null});return;}
        }
        throw new NoSuchMethodException("Button.onPress");
    }
    private static MouseButtonEvent mouse(double x,double y) throws Exception {
        for(Constructor<?> c:MouseButtonEvent.class.getConstructors()){
            Object[] args=new Object[c.getParameterCount()];int d=0,ints=0;int left=InputConstants.getKey("key.mouse.left").getValue();
            for(int i=0;i<args.length;i++){
                Class<?> t=c.getParameterTypes()[i];
                if(t==double.class)args[i]=d++==0?x:y;
                else if(t==int.class)args[i]=ints++==0?left:0;
                else if(t==boolean.class)args[i]=false;
                else{
                    Constructor<?> child=t.getDeclaredConstructors()[0];child.setAccessible(true);
                    Object[] values=new Object[child.getParameterCount()];
                    int k=0;for(int z=0;z<values.length;z++){Class<?> ct=child.getParameterTypes()[z];values[z]=ct==int.class?(k++==0?left:0):ct==boolean.class?false:null;}
                    args[i]=child.newInstance(values);
                }
            }
            return (MouseButtonEvent)c.newInstance(args);
        }
        throw new AssertionError("MouseButtonEvent constructor");
    }
    private static Button button(Screen screen,String id){
        String label=VideoCircles.tr(id).getString();
        for(Object w:screen.children())if(w instanceof Button b && b.getMessage().getString().equals(label))return b;
        throw new AssertionError("button "+id+" not found");
    }
    private static Button buttonField(Object o,String field) throws Exception{return (Button)field(o,field);}
    private static Set<Path> videos() {return new LinkedHashSet<>(GalleryScreen.videos(VideoCircles.folder()));}
    private static Recording active() throws Exception{return (Recording)field(VideoCircles.class,"active");}
    private static long shots() throws Exception{
        Path p=FabricLoader.getInstance().getGameDir().resolve("screenshots");
        if(!Files.isDirectory(p))return 0;
        try(Stream<Path> f=Files.list(p)){return f.filter(x->x.getFileName().toString().startsWith("Video_")&&x.toString().endsWith(".png")).count();}
    }
    private static void begin(Minecraft mc,Settings.Shape s,boolean hud,boolean game,boolean voice,boolean mic,boolean limit) throws Exception{
        require(active()==null,"already recording");
        Settings settings=VideoCircles.settings;
        settings.shape=s; settings.resolution=limit?128:256; settings.fps=limit?10:15;settings.kbps=500;settings.edge=s==Settings.Shape.ROUND?Settings.Edge.GREEN:s==Settings.Shape.PIXEL?Settings.Edge.BLUE:Settings.Edge.BLACK;
        settings.includeHud=hud;settings.preview=!limit;settings.game=game;settings.voice=voice;settings.mic=mic;settings.limit=limit;
        settings.save();
        prior=videos();
        var target=mc.gameRenderer.mainRenderTarget();
        expected=settings.dimensions(target.width,target.height);shape=s;
        key(mc,X);
        require(active()!=null && active().settings.shape==s,"X did not start recording");
        started=System.nanoTime();
        log("record "+s+" "+expected+" HUD="+hud+" game="+game+" mic="+mic+" voice="+voice+" limit="+limit);
    }
    private static Path finished() throws Exception{
        Set<Path> paths=videos();paths.removeAll(prior);
        if(paths.isEmpty())return null;
        require(paths.size()==1,"unexpected output count "+paths);
        return paths.iterator().next();
    }
    private static int rgb(ByteBuffer b,int w,int x,int y,int c){return Byte.toUnsignedInt(b.get((y*w+x)*4+c));}
    private static void inspect(Path clip,boolean hasAudio,boolean beep,boolean limit) throws Exception{
        try(NativePlayback p=NativePlayback.open(clip)){
            int w=p.width(),h=p.height();
            require(w==expected.width()&&h==expected.height(),"wrong dimensions "+w+"x"+h+" expected "+expected);
            require(p.durationMicros()>(limit?59_000_000L:900_000L),"clip is too short "+p.durationMicros());
            if(limit)require(p.durationMicros()<=60_500_000L,"auto-stop exceeded 60 seconds");
            require((p.sampleRate()>0)==hasAudio,"unexpected audio track "+p.sampleRate());
            ByteBuffer rgba=MemoryUtil.memAlloc(w*h*4);
            try{
                require(p.nextVideo(rgba)>=0,"first frame missing");
                if(shape==Settings.Shape.ROUND||shape==Settings.Shape.PIXEL){
                    int red=rgb(rgba,w,2,2,0),green=rgb(rgba,w,2,2,1),blue=rgb(rgba,w,2,2,2);
                    require(red<55&&(shape==Settings.Shape.ROUND?green>190&&blue<55:blue>190&&green<55),"incorrect corner mask RGB "+red+","+green+","+blue);
                    int cx=rgb(rgba,w,w/2,h/2,0),cy=rgb(rgba,w,w/2,h/2,1),cz=rgb(rgba,w,w/2,h/2,2);
                    require(Math.abs(cx-red)+Math.abs(cy-green)+Math.abs(cz-blue)>35,"whole clip is only the mask color");
                    if(shape==Settings.Shape.PIXEL){
                        int row=h/5;int inset=Settings.inset(shape,h,row);
                        require(inset>3,"pixel mask test edge");
                        require(rgb(rgba,w,Math.max(1,inset-4),row,2)>180,"pixel mask stepped boundary outside");
                    }
                }
                // Validate actual changing world frames, not a series of empty images.
                Set<Long> signatures=new HashSet<>();
                long last=-1,pts;int count=0;
                do {
                    long hash=1469598103934665603L;
                    for(int i=0;i<rgba.capacity();i+=Math.max(4,rgba.capacity()/1024)&~3)hash=(hash^rgba.get(i))*1099511628211L;
                    signatures.add(hash);count++;
                    if(count>=45)break;
                    pts=p.nextVideo(rgba);if(pts<0)break;
                    require(pts>=last,"non-monotonic video pts");last=pts;
                }while(true);
                require(count>=8,"too few decodable frames "+count);
                require(signatures.size()>=2,"all decoded scene frames identical");
                p.seek(p.durationMicros()/2);
                require(p.nextVideo(rgba)>=0,"decoder seek failed");
            }finally{MemoryUtil.memFree(rgba);}
            if(hasAudio){
                p.seek(0);
                ByteBuffer pcm=MemoryUtil.memAlloc(4096).order(ByteOrder.LITTLE_ENDIAN);
                int max=0,blocks=0;
                try{
                    int n;while((n=p.nextAudio(pcm))>0&&blocks++<500){
                        for(int i=0;i<n*2;i++)max=Math.max(max,Math.abs((int)pcm.getShort(i*2)));
                    }
                }finally{MemoryUtil.memFree(pcm);}
                require(blocks>0,"audio track contains no samples");
                if(beep)require(max>300,"synthetic loopback audio not recorded max="+max);
                else require(max<30,"audio present without microphone/game source max="+max);
                log("audio peak="+max+" sampleRate="+p.sampleRate());
            }
            report.add(clip.getFileName()+"|"+shape+"|"+w+"|"+h+"|"+p.durationMicros()+"|"+p.sampleRate());
            log("MP4_PASS "+clip.getFileName()+" "+shape+" "+w+"x"+h+" duration="+p.durationMicros()+" audio="+p.sampleRate());
        }
    }
    private static void tone(Minecraft mc) {
        mc.getSoundManager().play(SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("clipqa","signal"))),1.0F,1.0F));
    }

    public static void tick(Minecraft mc) {
        if(ended)return;
        try{
            if(++ticks>5000)throw new AssertionError("overall timeout phase="+phase);
            stepTicks++;
            switch(phase){
              case 0 -> {
                if(mc.gui.overlay()!=null)return;
                if(mc.gui.screen() instanceof TitleScreen || ticks>150){
                    mc.options.pauseOnLostFocus=false;
                    mc.createWorldOpenFlows().createFreshLevel("VideoClipsQA",new LevelSettings("Clip QA",GameType.CREATIVE,LevelSettings.DifficultySettings.DEFAULT,true,WorldDataConfiguration.DEFAULT),new WorldOptions(735921L,false,false),WorldPresets::createTestWorldDimensions,new TitleScreen());
                    next(1);
                }
              }
              case 1 -> {
                if(mc.player==null||mc.level==null||mc.gui.screen()!=null||mc.gui.overlay()!=null)return;
                if(stepTicks<40)return;
                yaw=mc.player.getYRot();pitch=mc.player.getXRot();
                require(NativeEncoder.supported(),"native encoder not supported");
                log("WORLD_READY voicechat="+WITH_VOICE+" gameAudioLoopback="+GameAudio.available());
                key(mc,F8);require(mc.gui.screen() instanceof OptionsScreen,"F8 options not open");
                next(2);
              }
              case 2 -> {
                var screen=(OptionsScreen)mc.gui.screen();
                press(button(screen,"low"));require(VideoCircles.settings.resolution==256&&VideoCircles.settings.fps==15&&VideoCircles.settings.kbps==500,"compact preset");
                press(button(screen,"maximum"));require(VideoCircles.settings.resolution==1440&&VideoCircles.settings.fps==60&&VideoCircles.settings.kbps==20000,"maximum preset");
                press(button(screen,"normal"));require(VideoCircles.settings.resolution==512&&VideoCircles.settings.fps==30&&VideoCircles.settings.kbps==2000,"standard preset");
                press(button(screen,"high"));require(VideoCircles.settings.resolution==1080&&VideoCircles.settings.fps==30&&VideoCircles.settings.kbps==8000,"high preset");
                ((EditBox)field(screen,"res")).setValue("255");((EditBox)field(screen,"fps")).setValue("99");((EditBox)field(screen,"rate")).setValue("123");
                key(mc,F8);require(mc.gui.screen()==null,"F8 did not close settings");Settings loaded=Settings.load();
                require(loaded.resolution==254&&loaded.fps==60&&loaded.kbps==200,"manual settings save/clamp "+loaded.resolution+" "+loaded.fps+" "+loaded.kbps);
                log("SETTINGS_PASS presets manual persistence");
                key(mc,F8);screen=(OptionsScreen)mc.gui.screen();press(button(screen,"low"));press(button(screen,"edit_preview"));
                require(mc.gui.screen() instanceof PreviewScreen,"preview editor failed");
                next(3);
              }
              case 3 -> {
                if(field(field(VideoCircles.class,"CAPTURE"),"previewTexture")==null)return;
                Settings s=VideoCircles.settings;
                Screen preview=mc.gui.screen();
                int w=(int)field(preview,"width"),h=(int)field(preview,"height");
                s.x=1;s.y=0;s.scale=.26;
                var box=s.previewBounds(w,h,VideoCircles.previewAspect(mc));
                double px=box.x()+box.width()/2.0,py=box.y()+box.height()/2.0;
                var event=mouse(px,py);log("preview mouse button="+event.button()+" expected="+InputConstants.getKey("key.mouse.left").getValue()+" at="+event.x()+","+event.y()+" box="+box);require(preview.mouseClicked(event,false),"preview drag press");
                preview.mouseDragged(mouse(px-40,py+30),-40,30);
                preview.mouseReleased(mouse(px-40,py+30));
                require(s.x<1&&s.y>0,"preview drag did not update position");
                s.scale=.4;
                press(button(mc.gui.screen(),"reset"));
                require(s.x==1&&s.y==0&&s.scale==.26,"preview reset failed");
                mc.gui.screen().onClose();require(mc.gui.screen() instanceof OptionsScreen,"preview return");
                key(mc,F8);require(mc.gui.screen()==null,"options close");
                log("PREVIEW_PASS rendered dragged and reset persisted");
                if(WITH_VOICE){begin(mc,Settings.Shape.SQUARE,true,false,true,true,false);next(20);break;}
                index=0;
                begin(mc,shapes.get(index),true,true,false,false,false);
                require(GameAudio.available(),"actual OpenAL loopback bridge not available");
                next(4);
              }
              case 4 -> {
                mc.player.setYRot(yaw+(float)(stepTicks*2));mc.player.setXRot(Math.clamp(pitch+(float)(stepTicks*.2),-25f,40f));
                if(index==0&&stepTicks%15==1)tone(mc);
                if(System.nanoTime()-started<1_900_000_000L)return;
                key(mc,X);require(active()==null,"X did not stop recording");next(5);
              }
              case 5 -> {
                Path p=finished();if(p==null)return;
                inspect(p,index==0||index==2,index==0,false);clips.add(p);
                if(++index<shapes.size()){begin(mc,shapes.get(index),index%2==0,false,index==2,index==2,false);next(4);}
                else{
                    begin(mc,Settings.Shape.FULL,false,false,false,false,true);next(6);
                }
              }
              case 6 -> {
                mc.player.setYRot(yaw+(float)(stepTicks*.25));
                if(active()!=null){require(System.nanoTime()-started<62_000_000_000L,"60s auto-stop failed");return;}
                require(System.nanoTime()-started>=59_500_000_000L,"recording stopped before limit");
                next(7);
              }
              case 7 -> {
                Path p=finished();if(p==null)return;
                inspect(p,false,false,true);clips.add(p);log("AUTO_STOP_PASS");
                Path legacy=VideoCircles.legacyFolder();Files.createDirectories(legacy);
                Files.copy(clips.get(0),legacy.resolve("qa-legacy.mp4"));
                key(mc,F8);require(mc.gui.screen() instanceof OptionsScreen,"gallery options navigation");
                press(button(mc.gui.screen(),"gallery"));require(mc.gui.screen() instanceof GalleryScreen,"gallery did not open");
                gallery=(PlayerScreen)mc.gui.screen();
                @SuppressWarnings("unchecked") List<Path> list=(List<Path>)field(gallery,"videos");
                require(list.size()==6&&list.stream().anyMatch(x->x.startsWith(legacy)),"legacy gallery/list count");
                next(8);
              }
              case 8 -> {
                session=(PlaybackSession)field(gallery,"playback");if(session==null||!session.ready()||field(gallery,"texture")==null)return;
                require(!session.failed()&&session.paused(),"gallery player failed or not paused");
                serialBefore=session.frameInfo().serial();
                press(buttonField(gallery,"play"));require(!session.paused(),"play button failed");next(9);
              }
              case 9 -> {
                if(session.position()<500_000L||session.frameInfo().serial()<=serialBefore)return;
                press(buttonField(gallery,"play"));require(session.paused(),"pause failed");
                pausedAt=session.position();next(10);
              }
              case 10 -> {
                if(stepTicks<10)return;
                require(Math.abs(session.position()-pausedAt)<150_000L,"paused clock continued");
                Object timeline=field(gallery,"timeline");
                int sx=(int)method(timeline,"getX"),sy=(int)method(timeline,"getY"),sw=(int)method(timeline,"getWidth");
                var event=mouse(sx+sw/2.0,sy+10);
                method(timeline,"onClick",event,false);method(timeline,"onRelease",event);
                next(11);
              }
              case 11 -> {
                if(Math.abs(session.position()-session.duration()/2)>200_000L)return;
                shotCount=shots();press(buttonField(gallery,"screenshot"));next(12);
              }
              case 12 -> {
                if(shots()!=shotCount+1)return;
                Path shotDir=FabricLoader.getInstance().getGameDir().resolve("screenshots");
                Path latest;try(var f=Files.list(shotDir)){latest=f.filter(p->p.getFileName().toString().startsWith("Video_")).max(Comparator.comparing(p->p.toFile().lastModified())).orElseThrow();}
                if(Files.size(latest)<32)return;
                try(var stream=Files.newInputStream(latest);NativeImage img=NativeImage.read(stream)){require(img.getWidth()>1&&img.getHeight()>1,"saved PNG invalid");}
                catch(java.io.IOException pending){return;}
                int old=(int)field(gallery,"index");press(buttonField(gallery,"nextVideo"));require((int)field(gallery,"index")!=old,"next clip didn't navigate");press(buttonField(gallery,"previousVideo"));require((int)field(gallery,"index")==old,"previous clip didn't navigate");
                log("GALLERY_PLAYBACK_PASS play pause seek PNG next previous legacy");
                @SuppressWarnings("unchecked") List<Path> list=(List<Path>)field(gallery,"videos");
                selected=list.get((int)field(gallery,"index"));collision=selected.resolveSibling("qa-collision.mp4");Files.copy(selected,collision);
                press(buttonField(gallery,"rename"));require(mc.gui.screen().getClass().getSimpleName().equals("RenameScreen"),"rename dialog missing");next(13);
              }
              case 13 -> {
                Screen ren=mc.gui.screen();EditBox box=(EditBox)field(ren,"input");box.setValue("../invalid");
                press(buttonField(ren,"submit"));require("gallery.rename_invalid".equals(field(ren,"error")),"invalid filename not rejected");
                box.setValue("qa-collision");press(buttonField(ren,"submit"));next(14);
              }
              case 14 -> {
                Screen ren=mc.gui.screen();if(!ren.getClass().getSimpleName().equals("RenameScreen")||! "gallery.rename_exists".equals(field(ren,"error")))return;
                require(Files.exists(selected)&&Files.exists(collision),"existing file overwritten");
                ((EditBox)field(ren,"input")).setValue("qa-renamed");press(buttonField(ren,"submit"));next(15);
              }
              case 15 -> {
                renamed=selected.resolveSibling("qa-renamed.mp4");
                if(mc.gui.screen()!=gallery||!Files.exists(renamed))return;
                require(!Files.exists(selected),"rename left original file");press(buttonField(gallery,"delete"));require(mc.gui.screen().getClass().getSimpleName().equals("ConfirmScreen"),"delete confirmation missing");
                press(buttonByText(mc.gui.screen(),net.minecraft.network.chat.Component.translatable("gui.cancel").getString()));
                require(Files.exists(renamed)&&mc.gui.screen()==gallery,"cancel delete removed file");
                press(buttonField(gallery,"delete"));press(buttonByText(mc.gui.screen(),VideoCircles.tr("delete").getString()));next(16);
              }
              case 16 -> {
                if(mc.gui.screen()!=gallery||Files.exists(renamed))return;
                require(Files.exists(collision),"delete affected different file");
                log("GALLERY_FILE_PASS invalid name collision rename delete cancel confirm");
                gallery.onClose();mc.gui.screen().onClose();
                require(active()==null,"recording left active");
                finish(mc,"ALL_CASES_PASS");
              }
              case 20 -> {
                mc.player.setYRot(yaw+stepTicks*2);
                if(System.nanoTime()-started<1_900_000_000L)return;
                key(mc,X);next(21);
              }
              case 21 -> {
                Path p=finished();if(p==null)return;
                inspect(p,true,false,false);
                log("VOICECHAT_NO_MIC_PASS");
                finish(mc,"VOICECHAT_CASE_PASS");
              }
            }
            if(phase!=6&&phase!=0&&phase!=1&&since()>45_000L)throw new AssertionError("phase timeout "+phase+" screen="+mc.gui.screen());
            if(phase==0&&since()>80_000L)throw new AssertionError("startup timeout");
            if(phase==1&&since()>60_000L)throw new AssertionError("world timeout");
        }catch(Throwable t){log("FAIL "+t);t.printStackTrace();ended=true;mc.stop();}
    }
    private static Button buttonByText(Screen s,String text){for(Object o:s.children())if(o instanceof Button b&&b.getMessage().getString().equals(text))return b;throw new AssertionError("button not found "+text);}
    private static void finish(Minecraft mc,String marker) throws Exception{
        Files.writeString(FabricLoader.getInstance().getGameDir().resolve("qa-recordings.txt"),String.join("\n",report));log(marker);ended=true;mc.stop();
    }
}
