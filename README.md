<img align="right" src="src/main/resources/assets/video_circles/icon.png" width="64" alt="Video Clips mod icon">

# Video Clips

Video Clips records gameplay directly in Minecraft. Start recording with one key and watch your clips in the in-game gallery without leaving the game.

![Video Clips gallery showing a full-screen recording](screenshots/fullscreen-gallery.png)

## Installation and compatibility

1. Install Fabric Loader and Fabric API for your Minecraft version.
2. Download the matching JAR from the table below and put it in your `mods` folder. If you're updating the mod, remove the old JAR.
3. Press **F8** to open the settings or **X** to start recording.

| Minecraft Java Edition | Java | Video Clips |
| --- | --- | --- |
| 1.21.4 | 21 | [1.21.4](dist/video-clips-1.2-mc1.21.4.jar) |
| 1.21.7 | 21 | [1.21.7](dist/video-clips-1.2-mc1.21.7.jar) |
| 1.21.11 | 21 | [1.21.11](dist/video-clips-1.2-mc1.21.11.jar) |
| 26.1.2 | 25 | [26.1.2](dist/video-clips-1.2-mc26.1.2.jar) |
| 26.2 | 25 | [26.2](dist/video-clips-1.2-mc26.2.jar) |
| 26.3 | 25 | [26.3](dist/video-clips-1.2-mc26.3.jar) |
| 26.4 | 25 | [26.4 (1.2)](dist/video-clips-1.2-mc26.4.jar) |
| 26.4.1 | 25 | [26.4.1 (1.2.1)](dist/video-clips-1.2.1-mc26.4.1.jar) |

[SHA-256 checksums for 1.2](dist/SHA256SUMS-1.2.txt) · [SHA-256 checksum for 1.2.1](dist/SHA256SUMS-1.2.1.txt).

For Minecraft 26.4.1, the 1.2.1 build was verified with Fabric Loader 0.20.1, Fabric API 0.170.1+26.4.1, and optional Simple Voice Chat 2.6.28+26.4.1. See the [gameplay test results](qa/26.4.1/README.md).

Video Clips is a client-side mod for Windows and Linux (x86-64). You don't need to install it on the server, and other players don't need it.

**Simple Voice Chat** is optional. Install the version that matches your Minecraft version if you want to record your microphone and other players' voices. Video and game audio recording work without it.

## Recording

- **X** starts and stops recording. The mod captures Minecraft, not your desktop.
- Four frame shapes: full screen with the original aspect ratio, square, circle, and pixel circle. For circular clips, you can fill the corners with black, green, or blue.
- You can hide the game interface in the recording while keeping it visible on your screen.
- Turn on the optional 60-second limit to stop recording automatically. It's off by default.
- Clips are saved locally in the `videos` folder as MP4 files (H.264 video and AAC audio). You don't need to install FFmpeg separately. You can start a new clip while the previous one is saving.
- When a clip is saved, the chat message lets you open the folder or delete that clip. You can also open the folder from the mod settings.

## Quality

| Preset | Side length | FPS | Video bitrate |
| --- | ---: | ---: | ---: |
| Compact | 256 px | 15 | 500 kbps |
| Standard | 512 px | 30 | 2,000 kbps |
| High | 1080 px | 30 | 8,000 kbps |
| Maximum | 1440 px | 60 | 20,000 kbps |

You can set the resolution, FPS, and video bitrate manually. In full-screen mode, the resolution setting controls the shorter side of the frame. The settings show the resulting resolution and the estimated file size per minute.

By default, the mod records in full screen at High quality with the game interface included.

### Recording performance

Version 1.2 uses asynchronous frame capture and reuses buffers to reduce work during rendering. On supported capture paths, pixel preparation also runs off the render thread. The quality presets and default settings are unchanged. See the [1.2 changelog](CHANGELOG.md).

The FPS setting is the target for the saved clip, not a minimum for Minecraft's frame rate. Performance depends on your hardware, scene, settings, and other running mods. If a new frame isn't ready in time, the clip repeats the previous frame rather than blocking gameplay.

## Audio and preview

- Separate toggles for game audio, your microphone, and other players' voices. Microphone and voice recording require Simple Voice Chat. The mod respects your microphone settings and the server's voice recording permissions.
- You can show a preview and timer on screen. Drag the preview to move it, resize it, reset its position, or turn it off. The preview and timer aren't included in the saved clip.

## Gallery

- Scroll through clips on the left, from newest to oldest, and watch them in the player on the right.
- Play, pause, seek, or cycle through clips. Playback follows Minecraft's master volume.
- Rename a clip without overwriting another file, delete it with confirmation, or save the current frame as a PNG in Minecraft's `screenshots` folder.
- The gallery also shows older recordings from the `video-circles` folder.

## Controls

| Default key | Action |
| --- | --- |
| **X** | Start or stop recording |
| **F8** | Open or close the settings |
| Not bound | Open the gallery directly |

You can change these keys in Minecraft's controls settings. You can also open the gallery from the Video Clips menu and close the settings with **Esc**.

## Interface languages

English, Russian, Spanish (Spain and Latin American variants), Portuguese (Brazil), German, French, Turkish, Simplified Chinese, Romanian, Polish, Ukrainian, Japanese, and Arabic. There are 13 languages and 19 locales in total.

## Screenshots

| Recording settings | Renaming a clip |
| --- | --- |
| [![Video Clips settings menu](screenshots/settings.png)](screenshots/settings.png) | [![Rename clip dialog](screenshots/rename-dialog.png)](screenshots/rename-dialog.png) |

| Square | Circle | Pixel circle |
| --- | --- | --- |
| [![Square recording in the gallery](screenshots/square-recording.png)](screenshots/square-recording.png) | [![Circular recording in the gallery](screenshots/circle-recording.png)](screenshots/circle-recording.png) | [![Pixel circle recording in the gallery](screenshots/pixel-circle-recording.png)](screenshots/pixel-circle-recording.png) |

## Building the 26.4.1 port

With JDK 25, run `./gradlew build` from `versions/26.4.1` (or `gradlew.bat build` on Windows). This port has its own Gradle 9.9 wrapper and uses Fabric Loom 1.20.2; the older version projects keep their existing build tooling. The JAR is written to `versions/26.4.1/build/libs`.

## License

See the [Video Clips license](LICENSE). The bundled FFmpeg and OpenH264 components retain their own licenses.
