# Changelog

## 1.2.1

- Added a separate Fabric build for Minecraft 26.4.1, with the matching Fabric API and optional Simple Voice Chat 2.6.28+26.4.1.
- Existing recording shapes, quality presets, audio options, preview, recording limit and gallery operations are unchanged.
- Verified the actual packaged JAR in Minecraft 26.4.1 on Linux, both with and without optional Simple Voice Chat. See the [QA results](qa/26.4.1/README.md).
- The 26.4.1 port uses an updated Loom and dedicated Gradle wrapper; previous Minecraft builds remain unchanged.

## 1.2

- Reuse GPU readback buffers and capture frames asynchronously across supported builds. Move pixel preparation off the render thread where the capture path supports it.
- Keep the existing quality presets, capture modes, audio controls, preview, and gallery. The recording FPS setting controls the saved clip, not Minecraft's minimum FPS.
- Provide separate Fabric JARs for Minecraft 1.21.4, 1.21.7, 1.21.11, 26.1.2, 26.2, 26.3, and 26.4. The 26.2 and 26.3 builds are no longer interchangeable.
