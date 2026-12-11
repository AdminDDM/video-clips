package io.github.rolano.videocircles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.gui.screens.Screen;

final class GalleryScreen extends PlayerScreen {
    private record Entry(Path path, FileTime modified) {}

    GalleryScreen(Screen previous) {
        super(previous, videos(VideoCircles.folder(), VideoCircles.legacyFolder()), 0);
    }

    static List<Path> videos(Path... folders) {
        List<Entry> entries=new ArrayList<>();
        Set<Path> seen=new HashSet<>();
        for (Path dir:folders) {
            if (!Files.isDirectory(dir)) continue;
            try (var stream=Files.newDirectoryStream(dir)) {
                for (Path file:stream) {
                    if (!file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp4")) continue;
                    Path path=file.toAbsolutePath().normalize();
                    if (!seen.add(path)) continue;
                    try {
                        var attrs=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                        if (attrs.isRegularFile()) entries.add(new Entry(path,attrs.lastModifiedTime()));
                    } catch (IOException | SecurityException ignored) {}
                }
            } catch (IOException | SecurityException | java.nio.file.DirectoryIteratorException e) {
                VideoCircles.LOG.warn("Could not read the recording folder",e);
            }
        }
        entries.sort(Comparator.comparing(Entry::modified).reversed().thenComparing(e->e.path().toString()));
        return entries.stream().map(Entry::path).toList();
    }

}
