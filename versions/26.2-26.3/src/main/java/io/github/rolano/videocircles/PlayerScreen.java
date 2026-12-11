package io.github.rolano.videocircles;

import com.mojang.blaze3d.platform.InputConstants;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import static io.github.rolano.videocircles.VideoCircles.tr;

public class PlayerScreen extends Screen {
    private static final AtomicLong IDS = new AtomicLong();
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");
    private final Screen previous;
    private final List<Path> videos;
    private final Identifier textureId = Identifier.fromNamespaceAndPath("video_circles", "player/" + IDS.incrementAndGet());
    private int index;
    private static final int LIST_X = 8;
    private static final int LIST_Y = 30;
    private static final int ROW_HEIGHT = 22;
    private int sidebarWidth;
    private int sideCount;
    private int scroll;
    private boolean scrollDrag;
    private int contentX;
    private int contentWidth;
    private int controlsY;
    private int bottomOfImage;
    private int imageWidth = 1;
    private int imageHeight = 1;
    private long serial;
    private PlaybackSession playback;
    private CompletableFuture<Void> released = CompletableFuture.completedFuture(null);
    private boolean fileBusy;
    private ClipTexture texture;
    private Button previousVideo;
    private Button nextVideo;
    private Button play;
    private Button screenshot;
    private Button rename;
    private Button delete;
    private PlayerIcon shownControl;
    private Timeline timeline;

    public PlayerScreen(Screen previous, List<Path> videos, int selectedIndex) {
        super(tr("gallery"));
        this.previous = previous;
        this.videos = new ArrayList<>(videos);
        index = Math.max(0, Math.min(selectedIndex, videos.size() - 1));
    }

    @Override protected void init() {
        sidebarWidth = Math.max(50, Math.min(196, width / 3));
        sideCount = Math.max(1, (height - LIST_Y - 10) / ROW_HEIGHT);
        scroll = Math.clamp(scroll, 0, scrollLimit());
        contentX = LIST_X + sidebarWidth + 8;
        contentWidth = Math.max(42, width - contentX - 8);
        Component backText = tr("player.back");
        int backWidth = Math.min(contentWidth - 28, Math.max(50, font.width(backText) + 12));
        int gap = 3;
        boolean compact = contentWidth < 6 * (20 + gap) + backWidth;
        controlsY = Math.max(50, height - (compact ? 50 : 27));
        bottomOfImage = Math.max(26, controlsY - 38);
        timeline = addRenderableWidget(new Timeline(contentX, controlsY - 24, contentWidth));
        int cell = Math.min(20, (contentWidth - gap * (compact ? 3 : 6)) / (compact ? 4 : 6));
        if (compact) backWidth = Math.min(backWidth, contentWidth - 2 * (cell + gap));
        int advance = cell + gap;
        int x = contentX + (contentWidth - (compact ? 4 * advance - gap : 6 * advance + backWidth)) / 2;
        previousVideo = icon(PlayerIcon.PREVIOUS, x, controlsY, cell, () -> navigate(-1));
        play = icon(PlayerIcon.PLAY, x + advance, controlsY, cell, this::toggle);
        shownControl = PlayerIcon.PLAY;
        nextVideo = icon(PlayerIcon.NEXT, x + 2 * advance, controlsY, cell, () -> navigate(1));
        screenshot = icon(PlayerIcon.SHOT, x + 3 * advance, controlsY, cell, this::saveFrame);
        int row2 = compact ? controlsY + 23 : controlsY;
        int first = compact ? contentX + (contentWidth - (2 * advance + backWidth)) / 2 : x + 4 * advance;
        rename = icon(PlayerIcon.RENAME, first, row2, cell, this::requestRename);
        delete = icon(PlayerIcon.DELETE, first + advance, row2, cell, this::requestDelete);
        addRenderableWidget(Button.builder(backText, clicked -> onClose())
            .bounds(first + 2 * advance, row2, backWidth, cell).build());
        for (int i = scroll; i < Math.min(videos.size(), scroll + sideCount); i++) {
            int row = i;
            String name = videos.get(i).getFileName().toString();
            String prefix = i == index ? "▸ " : "";
            int maxText = sidebarWidth - 24 - font.width(prefix);
            String shown = name;
            if (font.width(name) > maxText) shown = font.plainSubstrByWidth(name, Math.max(1, maxText - font.width("…"))) + "…";
            var text = Component.literal(prefix + shown);
            if (i == index) text.withColor(0x9be1ff);
            var b = addRenderableWidget(Button.builder(text, clicked -> select(row))
                .bounds(LIST_X + 3, LIST_Y + (i - scroll) * ROW_HEIGHT, sidebarWidth - 13, 20).build());
            b.setTooltip(Tooltip.create(Component.literal(name)));
        }
        if (playback == null && !videos.isEmpty() && !fileBusy) start();
        updateControls();
    }

    private enum PlayerIcon {
        PREVIOUS("⏪", "player.previous"), PLAY("⏵", "player.resume"), PAUSE("⏸", "player.pause"),
        NEXT("⏩", "player.next"), SHOT("⚅", "player.screenshot"), RENAME("✎", "gallery.rename"),
        DELETE("✖", "delete");
        final String symbol, label;
        PlayerIcon(String symbol, String label) { this.symbol = symbol; this.label = label; }
        Component text() {
            var text = Component.literal(symbol);
            return this == DELETE ? text.withColor(0xff5555) : text;
        }
        Component tooltip() { return tr(label); }
    }

    private Button icon(PlayerIcon icon, int x, int y, int width, Runnable action) {
        var b = addRenderableWidget(Button.builder(icon.text(), clicked -> action.run())
                .bounds(x, y, width, width).createNarration(factory -> icon == PlayerIcon.PLAY && shownControl != null
                    ? shownControl.tooltip().copy() : icon.tooltip().copy()).build());
        b.setTooltip(Tooltip.create(icon.tooltip()));
        return b;
    }

    private void start() {
        playback = new PlaybackSession(videos.get(index), true);
        if (timeline != null) timeline.reset();
    }

    private void navigate(int delta) {
        if (videos.size() > 1) select(Math.floorMod(index + delta, videos.size()));
    }

    private void select(int selected) {
        if (fileBusy || selected < 0 || selected >= videos.size() || selected == index) return;
        release();
        index = selected;
        keepSelectionInView();
        rebuildWidgets();
    }

    private void keepSelectionInView() {
        if (index < scroll) scroll = index;
        if (index >= scroll + sideCount) scroll = index - sideCount + 1;
    }

    private int scrollLimit() { return Math.max(0, videos.size() - sideCount); }

    private boolean scrollTo(int value) {
        int position = Math.clamp(value, 0, scrollLimit());
        if (position == scroll) return false;
        scroll = position;
        rebuildWidgets();
        return true;
    }

    private void sliderScroll(double y) {
        double portion = (y - LIST_Y) / Math.max(1, sideCount * ROW_HEIGHT);
        scrollTo((int)Math.round(Math.clamp(portion, 0, 1) * scrollLimit()));
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (x >= LIST_X && x < LIST_X + sidebarWidth && y >= LIST_Y && vertical != 0 && scrollLimit() > 0) {
            scrollTo(scroll - (int)Math.copySign(Math.max(1, Math.min(8, Math.abs(vertical) * 2)), vertical));
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.getKey("key.mouse.left").getValue() && scrollLimit() > 0
            && event.x() >= LIST_X + sidebarWidth - 8 && event.x() < LIST_X + sidebarWidth
            && event.y() >= LIST_Y && event.y() < LIST_Y + sideCount * ROW_HEIGHT) {
            scrollDrag = true;
            sliderScroll(event.y());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (scrollDrag && event.button() == InputConstants.getKey("key.mouse.left").getValue()) {
            sliderScroll(event.y());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (scrollDrag && event.button() == InputConstants.getKey("key.mouse.left").getValue()) {
            scrollDrag = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    private void toggle() {
        if (playback != null) playback.togglePause();
        updateControls();
    }

    private void updateControls() {
        boolean ready = playback != null && playback.ready() && !playback.failed();
        previousVideo.active = !fileBusy && videos.size() > 1;
        nextVideo.active = !fileBusy && videos.size() > 1;
        play.active = ready;
        var icon = ready && !playback.paused() && !playback.ended() ? PlayerIcon.PAUSE : PlayerIcon.PLAY;
        if (shownControl != icon) {
            shownControl = icon;
            play.setMessage(icon.text());
            play.setTooltip(Tooltip.create(icon.tooltip()));
        }
        timeline.active = ready && playback.duration() > 0;
        screenshot.active = texture != null;
        rename.active = !fileBusy && !videos.isEmpty();
        delete.active = !fileBusy && !videos.isEmpty();
        timeline.refresh();
    }

    private void renderFrame() {
        if (playback == null) return;
        var frame = playback.frameInfo();
        if (frame == null || serial == frame.serial()) return;
        if (texture == null) {
            var image = new NativeImage(frame.width(), frame.height(), false);
            long copied = playback.copyFrame(serial, image.getPointer());
            if (copied == serial) {
                image.close();
                return;
            }
            imageWidth = frame.width();
            imageHeight = frame.height();
            texture = new ClipTexture(minecraft, textureId, image);
            serial = copied;
        } else {
            long copied = playback.copyFrame(serial, texture.getPixels().getPointer());
            if (copied != serial) {
                serial = copied;
                texture.upload();
            }
        }
    }

    @Override public void tick() {
        super.tick();
        if (playback != null) playback.volume(minecraft.options.getSoundSourceVolume(SoundSource.MASTER));
        updateControls();
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (minecraft.level == null) super.extractBackground(graphics, mouseX, mouseY, delta);
        else {
            extractBlurredBackground(graphics);
            extractTransparentBackground(graphics);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        renderFrame();
        int center = contentX + contentWidth / 2;
        graphics.fill(LIST_X, 6, LIST_X + sidebarWidth, height - 7, 0x74101924);
        graphics.centeredText(font, title, LIST_X + sidebarWidth / 2, 13, 0xfff0f3f8);
        if (!videos.isEmpty()) {
            String titleText = videos.get(index).getFileName().toString();
            graphics.centeredText(font, font.plainSubstrByWidth(titleText, Math.max(8, contentWidth - 4)), center, 13, 0xffffffff);
        }
        if (texture != null) {
            int areaW = Math.max(1, contentWidth - 2);
            int areaH = Math.max(1, bottomOfImage - 24);
            double scale = Math.min((double)areaW / imageWidth, (double)areaH / imageHeight);
            int w = Math.max(1, (int)Math.round(imageWidth * scale));
            int h = Math.max(1, (int)Math.round(imageHeight * scale));
            int x = center - w / 2;
            int y = 24 + (areaH - h) / 2;
            graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xcc141a25);
            graphics.blit(textureId, x, y, x + w, y + h, 0, 1, 0, 1);
            screenshot.active = true;
        }
        if (videos.isEmpty()) {
            wrapped(graphics, font, tr("gallery.empty"), contentX + 4, Math.max(26, bottomOfImage / 2), Math.max(24, contentWidth - 8), 0xffdddddd);
        } else if (playback == null || playback.failed()) {
            wrapped(graphics, font, tr("player.error"), contentX + 4, Math.max(26, bottomOfImage / 2), Math.max(24, contentWidth - 8), 0xffff8888);
        } else if (texture == null) {
            graphics.centeredText(font, tr("player.loading"), center, Math.max(26, bottomOfImage / 2), 0xffd3d9e8);
        } else if (playback.audioUnavailable()) {
            graphics.centeredText(font, tr("player.audio_unavailable"), center, Math.max(26, controlsY - 36), 0xffffcc88);
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (scrollLimit() > 0) {
            int x = LIST_X + sidebarWidth - 7;
            int track = sideCount * ROW_HEIGHT - 2;
            int thumb = Math.max(8, track * sideCount / videos.size());
            int y = LIST_Y + (track - thumb) * scroll / scrollLimit();
            graphics.fill(x, LIST_Y, x + 4, LIST_Y + track, 0x70303645);
            graphics.fill(x, y, x + 4, y + thumb, 0xff8e9bb0);
        }
    }

    private static void wrapped(GuiGraphicsExtractor graphics,net.minecraft.client.gui.Font font,Component text,int x,int y,int width,int color) {
        for (var line:font.split(text,width)) {
            graphics.text(font,line,x,y,color);
            y+=font.lineHeight;
        }
    }

    private void saveFrame() {
        if (texture == null || texture.getPixels() == null) return;
        var snapshot = new NativeImage(imageWidth, imageHeight, false);
        snapshot.copyFrom(texture.getPixels());
        var client = minecraft;
        Thread.ofVirtual().name("video-clips-screenshot").start(() -> {
            Path target = null;
            try (snapshot) {
                Path folder = FabricLoader.getInstance().getGameDir().resolve("screenshots");
                Files.createDirectories(folder);
                String stamp = FILE_TIME.format(LocalDateTime.now());
                for (int i = 0; ; i++) {
                    var path = folder.resolve(i == 0 ? "Video_" + stamp + ".png" : "Video_" + stamp + "_" + i + ".png");
                    try {
                        target = Files.createFile(path);
                        break;
                    } catch (java.nio.file.FileAlreadyExistsException ignored) {
                    }
                }
                snapshot.writeToFile(target);
                client.execute(() -> VideoCircles.note(client, "player.screenshot_saved"));
            } catch (Exception e) {
                if (target != null) {
                    try { Files.deleteIfExists(target); }
                    catch (Exception ignored) {
                    }
                }
                VideoCircles.LOG.warn("Could not save frame screenshot", e);
                client.execute(() -> VideoCircles.note(client, "player.screenshot_failed"));
            }
        });
    }

    private void requestRename() {
        if (fileBusy || videos.isEmpty()) return;
        minecraft.gui.setScreen(new RenameScreen(videos.get(index)));
    }

    private void requestDelete() {
        if (fileBusy || videos.isEmpty()) return;
        Path path = videos.get(index);
        minecraft.gui.setScreen(new ConfirmScreen(approved -> {
            if (fileBusy) return;
            Screen owner = minecraft.gui.screen();
            if (!approved) {
                minecraft.gui.setScreen(this);
                return;
            }
            runFileAction(path, null, error -> {
                if (error == null) VideoCircles.note(minecraft, "deleted");
                else VideoCircles.note(minecraft, "delete_error");
                if (minecraft.gui.screen() == owner) minecraft.gui.setScreen(this);
            });
        }, tr("gallery.delete_title"), Component.literal(path.getFileName().toString()), tr("delete").withColor(0xff5555), Component.translatable("gui.cancel")));
    }

    private void runFileAction(Path source, Path target, Consumer<Exception> completion) {
        if (fileBusy) return;
        fileBusy = true;
        var closeWait = released;
        var client = minecraft;
        Thread.ofVirtual().name("video-clips-file-action").start(() -> {
            Exception failure = null;
            try {
                closeWait.get(10, TimeUnit.SECONDS);
                if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Recording not found");
                if (target == null) Files.delete(source);
                else Files.move(source, target);
            } catch (Exception e) {
                failure = e;
                if (!(e instanceof FileAlreadyExistsException)) VideoCircles.LOG.warn("Could not change saved recording", e);
            }
            Exception result = failure;
            client.execute(() -> {
                fileBusy = false;
                if (result == null) {
                    SavedVideos.relocated(source, target);
                    int position = videos.indexOf(source);
                    if (position >= 0) {
                        if (target == null) videos.remove(position);
                        else videos.set(position, target);
                    }
                    index = Math.clamp(index, 0, Math.max(0, videos.size() - 1));
                    keepSelectionInView();
                }
                completion.accept(result);
            });
        });
    }

    private final class RenameScreen extends Screen {
        private final Path path;
        private EditBox input;
        private Button submit;
        private String error;

        RenameScreen(Path path) {
            super(tr("gallery.rename_title"));
            this.path = path;
        }

        @Override protected void init() {
            int w = Math.max(52, Math.min(width - 20, 260));
            int x = (width - w) / 2;
            int y = height / 2 - 16;
            String value = input == null ? fileStem(path.getFileName().toString()) : input.getValue();
            input = new EditBox(font, x, y, w, 20, tr("gallery.name"));
            input.setMaxLength(160);
            input.setValue(value);
            addRenderableWidget(input);
            setInitialFocus(input);
            submit = addRenderableWidget(Button.builder(tr("gallery.rename"), b -> submit())
                .bounds(x, y + 28, (w - 4) / 2, 20).build());
            submit.active = !fileBusy;
            addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(x + (w - 4) / 2 + 4, y + 28, (w - 4) / 2, 20).build());
        }

        private void submit() {
            if (fileBusy) return;
            String name = fileStem(input.getValue().strip());
            if (!validName(name)) {
                error = "gallery.rename_invalid";
                return;
            }
            Path target;
            try {
                target = path.resolveSibling(name + ".mp4");
            } catch (InvalidPathException e) {
                error = "gallery.rename_invalid";
                return;
            }
            if (path.getFileName().toString().equals(target.getFileName().toString())) {
                onClose();
                return;
            }
            error = null;
            submit.active = false;
            runFileAction(path, target, failure -> {
                if (minecraft.gui.screen() != this) return;
                if (failure == null) minecraft.gui.setScreen(PlayerScreen.this);
                else {
                    error = failure instanceof FileAlreadyExistsException ? "gallery.rename_exists" : "gallery.rename_error";
                    submit.active = true;
                }
            });
        }

        @Override public boolean keyPressed(KeyEvent event) {
            if (event.key() == InputConstants.getKey("key.keyboard.enter").getValue() || event.key() == InputConstants.getKey("key.keyboard.keypad.enter").getValue()) {
                submit();
                return true;
            }
            return super.keyPressed(event);
        }

        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            graphics.centeredText(font, title, width / 2, height / 2 - 45, 0xffffffff);
            graphics.text(font, tr("gallery.name"), input.getX(), height / 2 - 28, 0xffcccccc);
            if (error != null) wrapped(graphics, font, tr(error), input.getX(), height / 2 + 38, input.getWidth(), 0xffff9999);
        }

        @Override public boolean isPauseScreen() { return false; }
        @Override public void onClose() { if (!fileBusy) minecraft.gui.setScreen(PlayerScreen.this); }
    }

    private static String fileStem(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".mp4") ? name.substring(0, name.length() - 4) : name;
    }

    private static boolean validName(String name) {
        if (name.isBlank() || name.endsWith(".") || name.endsWith(" ") || name.equals(".") || name.equals("..")) return false;
        if (name.chars().anyMatch(c -> c < 32 || "<>:\"/\\|?*".indexOf(c) >= 0)) return false;
        return !name.split("\\.", 2)[0].toUpperCase(Locale.ROOT).matches("CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]");
    }

    private void release() {
        if (playback != null) {
            playback.close();
            released = CompletableFuture.allOf(released, playback.released());
            playback = null;
        }
        if (texture != null) {
            texture.close();
            texture = null;
        }
        serial = 0;
    }

    @Override public void removed() {
        release();
        super.removed();
    }

    @Override public void onClose() { minecraft.gui.setScreen(previous); }

    @Override public boolean isPauseScreen() { return false; }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.getKey("key.keyboard.space").getValue() && play != null && play.active && getFocused() == null) {
            toggle();
            return true;
        }
        return super.keyPressed(event);
    }

    private static String displayTime(long micros) {
        long seconds = Math.max(0, micros / 1_000_000);
        if (seconds >= 3600) return String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private final class Timeline extends AbstractSliderButton {
        private boolean dragging;

        Timeline(int x, int y, int w) {
            super(x, y, w, 20, Component.empty(), 0);
            setTooltip(Tooltip.create(tr("player.seek")));
        }

        void reset() {
            dragging = false;
            value = 0;
            updateMessage();
        }

        void refresh() {
            if (dragging || playback == null) return;
            long total = playback.duration();
            value = total > 0 ? Math.min(1, (double)playback.position() / total) : 0;
            updateMessage();
        }

        @Override public void onClick(MouseButtonEvent event, boolean doubleClick) {
            dragging = true;
            super.onClick(event, doubleClick);
        }

        @Override public void onRelease(MouseButtonEvent event) {
            super.onRelease(event);
            if (!dragging) return;
            dragging = false;
            applyValue();
        }

        @Override protected void updateMessage() {
            long total = playback == null ? 0 : playback.duration();
            long now = total > 0 ? (long)(value * total) : playback == null ? 0 : playback.position();
            setMessage(Component.literal(displayTime(now) + " / " + displayTime(total)));
        }

        @Override protected void applyValue() {
            if (!dragging && playback != null) playback.seek((long)(playback.duration() * value));
        }
    }
}
