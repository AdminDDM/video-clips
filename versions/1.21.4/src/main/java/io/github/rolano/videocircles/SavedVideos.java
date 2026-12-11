package io.github.rolano.videocircles;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import static io.github.rolano.videocircles.VideoCircles.tr;

final class SavedVideos {
    private static final String COMMAND="videocircles_local";
    private static final Map<String,Path> recent=new LinkedHashMap<>();

    static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher,registry)->dispatcher.register(
                ClientCommandManager.literal(COMMAND).then(ClientCommandManager.literal("delete").then(
                        ClientCommandManager.argument("id",StringArgumentType.word()).executes(ctx->
                                delete(Minecraft.getInstance(),StringArgumentType.getString(ctx,"id")))))));
    }

    static void notifySaved(Minecraft mc,Path path) {
        VideoCircles.note(mc,"saved");
        if (mc.player==null) return;
        if (recent.size()>=256) recent.remove(recent.keySet().iterator().next());
        String token=UUID.randomUUID().toString();
        recent.put(token,path);
        mc.gui.getChat().addMessage(tr("saved_chat").append(" ")
                .append(tr("open").withStyle(style->style.withUnderlined(true).withColor(0x55ffff)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE,VideoCircles.folder().toString()))))
                .append(" · ").append(tr("delete").withStyle(style->style.withUnderlined(true).withColor(0xff7777)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,"/"+COMMAND+" delete "+token)))));
    }

    static void relocated(Path oldPath,Path newPath) {
        if (newPath==null) recent.values().removeIf(path->path.equals(oldPath));
        else recent.replaceAll((id,path)->path.equals(oldPath)?newPath:path);
    }

    private static int delete(Minecraft mc,String token) {
        Path video=recent.get(token),folder=VideoCircles.folder().normalize();
        if (video==null || !folder.equals(video.normalize().getParent()) ||
                !Files.isRegularFile(video,LinkOption.NOFOLLOW_LINKS)) {
            recent.remove(token);
            message(mc,"expired");
            return 0;
        }
        try {
            Files.delete(video);
            recent.remove(token);
            message(mc,"deleted");
            return 1;
        } catch (IOException | SecurityException e) {
            VideoCircles.LOG.warn("Could not delete recording",e);
            message(mc,"delete_error");
            return 0;
        }
    }

    private static void message(Minecraft mc,String key) {
        if (mc.player!=null) mc.gui.getChat().addMessage(tr(key));
        VideoCircles.note(mc,key);
    }
}
