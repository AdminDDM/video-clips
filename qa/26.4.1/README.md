# Video Clips 1.2.1 — Minecraft 26.4.1 QA

[Passing CI run](https://github.com/AdminDDM/video-clips/actions/runs/52415506414)

The test uses the **exact production JAR** and a separately compiled QA mod, running in a real local Minecraft world on Linux x86-64 using Mesa/EGL and SDL's offscreen OpenGL backend. Java 25; Fabric Loader 0.20.1; Fabric API 0.170.1+26.4.1; second run with optional Simple Voice Chat 2.6.28+26.4.1. The QA fixture and synthetic audio resource are not part of the production JAR.

## Verified

- Actual keyboard-handler X/F8 events start/stop recording and open/close settings.
- All four quality presets, manual resolution/FPS/bitrate validation, and settings persistence.
- Live preview render, mouse dragging and reset.
- Full screen (456×256), square, round with green corners, and pixel circle with blue corners (256×256); native decoding checked dimensions, shaped corner pixels, pixel steps, nonempty changing gameplay frames and seek.
- Recording with and without HUD exercised both capture paths. The actual 60-second auto-stop yielded a 228×128, 10 FPS video with duration exactly 60.000 seconds.
- Actual OpenAL loopback captured a generated one-second test tone at 48 kHz, with decoded peak 5117; no copyrighted music was used. Turning all audio off produced no audio stream. With voice/mic flags enabled but no input, AAC contained silent PCM (peak 0).
- Gallery opens, plays, pauses, seeks using the timeline, exports a valid PNG, changes clips, includes the legacy folder, rejects invalid names and overwrite collisions, renames, and supports delete cancellation and confirmation.
- Simple Voice Chat installed without a connected microphone or voice peers: recording and settings/preview continue working without a crash, silent PCM decoded.
- Independent ffprobe inspection of all remaining clips (six recordings and one test copy) confirmed H.264 video in MP4, 15 FPS for the short recordings and 10 FPS for the 60-second test, and AAC only where audio was enabled.
- Both Linux and Windows embedded native files matched their bundled SHA-256 checksums. The release JAR passed ZIP CRC checks and contains no QA fixture.

The test does not claim Windows runtime testing, physical microphone or remote-peer recording, audible speaker playback, a separate pixel-perfect HUD comparison, or a concurrent save/start stress test.

## Reproduce

Manually dispatch the **Video Clips 26.4.1 actual release QA** workflow. It builds version 1.2.1, generates an artificial test signal for the test mod only, and launches the production JAR independently with and without Voice Chat. The launcher fetches the official game/dependency JARs and selected non-audio UI/font assets only (no commercial music). It validates the saved clips through the shipped decoder and ffprobe.

Release JAR SHA-256: `c15969ed53d265e50758502f26c1be2075148e741e2ffa4f6d1b77d9b8610570`.
