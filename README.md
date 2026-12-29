# TeleZoom 100x

A modern Android camera app built with **Kotlin**, **Jetpack Compose**, **Material 3**, and **CameraX 1.4**, engineered for smooth **0.6×–100× hybrid zoom** across any Android device (API 26+).

## How 100× Zoom Works

Smartphone hardware cameras vary widely (`maxZoomRatio` is typically `5×–10×` on standard phones and `30×–100×` on flagship periscope devices). **TeleZoom 100x** transparently bridges real device optics to `100×`:

| Tier | Range | Behavior |
| --- | --- | --- |
| **Ultra-Wide** | `< 0.95×` (if supported) | Drives CameraX ultra-wide hardware zoom ratio |
| **Optical / ISP** | `1×` to device `hwMaxZoom` | Drives real `cameraControl.setZoomRatio(...)` with zero extra crop |
| **Hybrid** | `hwMaxZoom` to `3× hwMaxZoom` | Hardware max + GPU crop viewfinder + progressive upscale + subtle edge sharpening |
| **Digital** | Up to `100×` | Hardware max + live drag-to-pan + Zoom Radar PiP + gyro Zoom Lock + optional 3-frame burst noise averaging |

## Key Features

- **Logarithmic Zoom Ruler & Dynamic Presets** (`0.6×` when supported, `1×`, `2×`, `5×`, `10×`, `30×`, `50×`, `100×`) with optical/hybrid/digital color zones and haptic detents.
- **Pinch-to-Zoom, Drag-to-Pan, Tap-to-Focus & Double-Tap Jump** (`1× ↔ 10× ↔ 30×`), with coordinate-inverted AF/AE metering even when digitally zoomed.
- **Floating Zoom Radar (PiP Finder Map)** auto-appears above `10×` showing your exact crop target inside the hardware frame, tap-to-recenter, and **Zoom Lock** toggle.
- **Gyro-Assisted Zoom Lock Stabilization**: dampens pinch/pan sensitivity above `20×` and uses a leaky-integrated gyroscope offset to steady handheld micro-tremors.
- **3-Frame Super-Res Capture (`SR`)**: captures 3 rapid frames above hardware max, crops, averages pixel buffers to attenuate noise, progressively upscales in `<= 2×` steps, and applies edge-aware unsharp masking.
- **Photo & Video Capture** saved to `Pictures/TeleZoom100x` and `Movies/TeleZoom100x` via `MediaStore`, plus Flash/Torch, Grid (`3×3` / Crosshair / Golden), Horizon Level, Timer (`3s`/`10s`), EV slider, Volume button shutter, and an in-app pinch-zoom **Gallery Viewer**.

## Project Structure

- `app/src/main/java/com/telezoom/camera/zoom/` — Pure Kotlin `HybridZoomEngine` & `ImageEnhancer` (unit-tested on JVM)
- `app/src/main/java/com/telezoom/camera/camera/` — `CameraController` (CameraX), `ZoomImageProcessor`, `MotionStabilizer`, `MediaRepository`
- `app/src/main/java/com/telezoom/camera/ui/` — `CameraViewModel`, `CameraScreen`, and modular Compose components (`ZoomRuler`, `ZoomRadar`, `ViewfinderOverlays`, `SettingsSheet`, `GalleryViewer`)

## Download APK

**[Download TeleZoom100x-v1.0.0-debug.apk (20 MB)](https://github.com/simplisticrahul/TeleZoom100x/raw/refs/heads/main/releases/TeleZoom100x-v1.0.0-debug.apk)**

Open the link on your Android device (Android 8.0 / API 26+), tap the downloaded APK, and allow installation from your browser or Files app when prompted.

> Debug-signed APK built from `main`. All 15 JVM unit tests pass; on-device camera/sensor hardware testing is recommended.

## Build & Test

```bash
gradle testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
