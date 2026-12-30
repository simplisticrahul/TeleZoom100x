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
- **Live Interactive Zoom Radar (PiP Finder Map)** streams at ~9 fps even at `30×–100×` digital zoom, shows a `LIVE` dot and active crop crosshair box, supports direct drag-to-aim panning inside the mini-map, tap-to-recenter, and **Zoom Lock** toggle.
- **Hardware OIS & EIS Stabilization**: probes real device lens capabilities via `Camera2Interop` & CameraX 1.4 (`LENS_OPTICAL_STABILIZATION_MODE_ON`, `CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION` / `ON`, `setVideoStabilizationEnabled`, `setPreviewStabilizationEnabled`), with live toggle chips (`OIS` / `EIS`) layered with gyro **Zoom Lock**.
- **Cinematic Video Mode (`CINEMATIC`)**: prefers `4K UHD` → `1080p FHD` with `24fps` film cadence (when supported by lens), hardware stabilization, `2.39:1` anamorphic framing guides, live film looks (`Cine Teal`, `Warm Film`, `Noir`, `Natural`), and smooth cubic ease-in-out **Rack Zoom** when tapping presets while recording.
- **Computational Photo Tone Engine** ([`PhotoQualityEnhancer`](app/src/main/java/com/telezoom/camera/camera/PhotoQualityEnhancer.kt)): high-quality Camera2 ISP requests (`TONEMAP`, `EDGE`, `NOISE_REDUCTION`, `SHADING`, `HOT_PIXEL`) paired with chroma-only shadow denoise, adaptive shadow lift, smooth highlight roll-off, smart skin-safe vibrance, and Photographic Styles (`PRO`, `RICH`, `WARM`, `COOL`, `ISP`).
- **3-Frame Super-Res Capture (`SR`)**: captures 3 rapid frames above hardware max, crops, averages pixel buffers to attenuate noise, progressively upscales in `<= 2×` steps, and applies edge-aware unsharp masking.
- **Location & Time-Aware Moon Zoom (`MOON`)**:
  - Uses GPS/network location (`LocationManager`) + UTC clock to compute live Moon phase, illumination %, distance, angular diameter, Altitude, Azimuth, and hemisphere-accurate bright-limb tilt ([`LunarEphemeris`](app/src/main/java/com/telezoom/camera/moon/LunarEphemeris.kt)).
  - Real-time sky compass pointer (`TYPE_ROTATION_VECTOR`) + bright-orb dark-sky visual detector ([`MoonDetector`](app/src/main/java/com/telezoom/camera/moon/MoonDetector.kt)) auto-detect the Moon above `8×` and drop exposure (`EV`) to prevent highlight blowout.
  - Captures **5-frame centroid-aligned burst stacks** ([`MoonEnhancer`](app/src/main/java/com/telezoom/camera/moon/MoonEnhancer.kt)) with continuous twilight-safe sky denoising and lunar-masked clarity (`REAL`), plus a clearly labeled **`ASTRO`** mode using **auto-rotated frequency-separation detail transfer** from bundled public-domain **NASA/Goddard SVS CGI Moon Kit** maps (`moon_lro_color.jpg` & `moon_lola_dem.jpg`, LROC/LOLA, Arizona State University — no NASA endorsement implied) matched to your real photo's color temperature, optical softness, feathered limb, sky halo, clouds, and grain (no pasted sticker overlay in the live viewfinder).
- **Photo & Video Capture** saved to `Pictures/TeleZoom100x` and `Movies/TeleZoom100x` via `MediaStore`, plus Flash/Torch, Grid (`3×3` / Crosshair / Golden), Horizon Level, Timer (`3s`/`10s`), EV slider, Volume button shutter, and an in-app pinch-zoom **Gallery Viewer**.

## Project Structure

- `app/src/main/java/com/telezoom/camera/zoom/` — Pure Kotlin `HybridZoomEngine` & `ImageEnhancer` (unit-tested on JVM)
- `app/src/main/java/com/telezoom/camera/moon/` — Pure Kotlin `LunarEphemeris`, `MoonDetector`, `LunarSurfaceRenderer`, `MoonEnhancer`, and Android `LocationAndSkyProvider`
- `app/src/main/java/com/telezoom/camera/camera/` — `CameraController` (CameraX + Camera2Interop OIS/EIS/Cinematic), `PhotoQualityEnhancer`, `ZoomImageProcessor`, `MotionStabilizer`, `MediaRepository`
- `app/src/main/java/com/telezoom/camera/ui/` — `CameraViewModel`, `CameraScreen`, and modular Compose components (`ZoomRuler`, `ZoomRadar`, `MoonHud`, `ViewfinderOverlays`, `SettingsSheet`, `GalleryViewer`)

## Download APK

**[Download TeleZoom100x-v1.3.0-debug.apk (~20 MB)](https://github.com/simplisticrahul/TeleZoom100x/raw/refs/heads/main/releases/TeleZoom100x-v1.3.0-debug.apk)**

Open the link on your Android device (Android 8.0 / API 26+), tap the downloaded APK, and allow installation from your browser or Files app when prompted.

> Debug-signed APK built from `main`. All JVM unit tests pass; on-device camera/sensor hardware testing is recommended.

## Build & Test

```bash
gradle testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
