# Changelog

## 1.2

- Reuse GPU readback buffers and capture frames asynchronously across supported builds. Move pixel preparation off the render thread where the capture path supports it.
- Keep the existing quality presets, capture modes, audio controls, preview, and gallery. The recording FPS setting controls the saved clip, not Minecraft's minimum FPS.
- Provide separate Fabric JARs for Minecraft 1.21.4, 1.21.7, 1.21.11, 26.1.2, 26.2, 26.3, and 26.4. The 26.2 and 26.3 builds are no longer interchangeable.
