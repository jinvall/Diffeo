# Video Pixel Diff (Android)

**Video Pixel Diff** is an offline, CPU-only native Android application built with Kotlin and Jetpack Compose that compares a selected baseline frame from a reference video against frames across a second comparison video recorded from the same stationary camera at a different time.

## Features

- **Zero-Permission Media Access:** Uses Android's Storage Access Framework (`OpenDocument` / `CreateDocument`) to select MP4, MOV, and MKV videos and export results without broad storage permissions or modifying original source files.
- **Interactive Reference Frame Selection:** Play/pause preview, timeline scrubbing, exact frame-by-frame stepping (`-1 Frame` / `+1 Frame`), manual timestamp entry (`mm:ss.mmm` or seconds), and explicit baseline locking.
- **Exact Pixel Comparison Engine:**
  - `D(x, y) = max(|R1 - R2|, |G1 - G2|, |B1 - B2|)`
  - Pixel marked changed iff `D(x, y) > threshold` (`0–255`, default `25`).
  - Preserves raw difference bytes independently of visualization.
- **Cumulative Change Map:** Logical OR accumulation across every analyzed frame, maintaining unique changed-pixel counts, percentages, and earliest detection timestamps per region.
- **Optional Alignment & Brightness Normalization:** Coarse-to-fine ZNCC translational registration (`ImageAligner`) and median-luma exposure compensation (`BrightnessNormalizer`). The reference image is never silently altered, and alignment failures are explicitly reported.
- **Optional Single-Video or Two-Video Mode:** Scan frames within a single stationary video against any baseline frame, or compare across two separate recordings.
- **Interactive Region-of-Interest (ROI), Shape & Freehand Rope Butt-Joint Engine:**
  - Three inspection modes: **Full Frame**, **Selected Region**, and **Joint (A vs B)**.
  - Three ROI shape tools (`RoiMaskHelper` & `RoiSelectorOverlay`): **Crop / Box** (drag & resize rectangle), **Circle / Oval** (drag & resize ellipse), and **Freehand Rope** (draw closed polygon loops with your finger directly around Zone A and Zone B), plus 1-tap **Split Vertical Joint** and **Split Horizontal Joint** presets.
  - Coarse-to-fine continuous bilinear ZNCC tracking (`MicroMotionAnalyzer`) operates strictly inside the selected shape/rope masks, resolving sub-pixel shifts (`< 0.05 px`) inside each zone and computing relative piece-to-piece movement (`dxB - dxA`, `dyB - dyA`) to separate true joint slip from shared camera vibration.
  - Optional native-resolution ROI processing (up to `1920p`), configurable micro-motion alert threshold (`0.05–2.00 px`), and visual diff gain amplification (`1x / 4x / 8x`) in the Inspector.
- **Background Processing & Checkpointing:** WorkManager `CoroutineWorker` with `dataSync` foreground notification, ETA estimation, pause/resume checkpointing, and cancellation.
- **Results Inspector & Exports:** Pinch-to-zoom/pan viewer across 6 views (Reference, Comparison, Absolute Diff, Binary Mask, Color Overlay, Cumulative Map), `Changed Only` and `Micro-Motion` frame filters, Room history persistence, and SAF exports for PNGs (with crisp Cyan/Amber ROI overlays), H.264 MP4 annotated video (`MediaCodec` + `MediaMuxer`), CSV, JSON, and self-contained HTML reports.

## Architecture

Modular MVVM architecture under `app/src/main/java/com/example/`:

- `domain/model/` — Immutable domain models (`VideoMetadata`, `ComparisonSettings`, `AnalysisRegionMode`, `NormalizedRect`, `MicroMotionStats`, `FrameDiffStats`, `CumulativeChangeSummary`, `AnalysisRunDetail`).
- `decoding/` — `VideoMetadataExtractor` and `MediaCodecFrameDecoder` (incremental `MediaExtractor` + `MediaCodec` YUV420-to-ARGB CPU decoder with bounded buffer reuse).
- `alignment/` — `ImageAligner` (2-level ZNCC translational registration) and `MicroMotionAnalyzer` (coarse-to-fine continuous bilinear sub-pixel ROI & relative butt-joint displacement analyzer).
- `processing/` — `PixelDiffEngine`, `DimensionNormalizer`, `BrightnessNormalizer`, `RegionDetector`, `CumulativeChangeMap`, and `FrameComparisonPipeline`.
- `data/` & `storage/` — Room database (`AnalysisDatabase`, `AnalysisDao`), `SettingsDataStore`, `AnalysisRepository`, and `ArtifactStorage`.
- `workers/` — `VideoComparisonWorker`, `VideoComparisonRunner`, and `AnalysisControlBus`.
- `reporting/` — `ExportEngine` for PNG, MP4, CSV, JSON, and HTML outputs.
- `ui/` — Jetpack Compose screens (`WorkspaceScreen`, `ResultsScreen`, `HistoryScreen`, `SettingsScreen`), `RoiSelectorOverlay`, `ZoomableImageViewport`, `ReferenceVideoPreview`, and adaptive `NavigationBar`/`NavigationRail` shell.

## Pixel Comparison Mathematics

1. **Dimension Normalization:** If comparison resolution `(w2, h2)` differs from baseline `(w1, h1)`, the comparison frame is bilinearly resampled to `(w1, h1)`. The reference frame is never altered.
2. **Optional Alignment:** Zero-Mean Normalized Cross-Correlation (ZNCC) searches translational offsets `dx, dy ∈ [-20, +20]` on luminance. Shifts below confidence `0.35` fail gracefully and leave the comparison frame unshifted.
3. **Channel Difference:** For each pixel `(x, y)`:
   `D(x, y) = max(|R1 - R2|, |G1 - G2|, |B1 - B2|)`
4. **Thresholding:** `mask(x, y) = 1` if `D(x, y) > threshold`, else `0`.
5. **Cumulative Map:** `cumulative(x, y) = cumulative(x, y) OR mask(x, y)`, recording the earliest timestamp `t` where `mask(x, y) == 1`.

## Dependencies

- Jetpack Compose BOM `2024.09.00` + Material 3 + Navigation Compose `2.8.9`
- Room `2.7.0` (KSP)
- DataStore Preferences `1.1.7`
- WorkManager `2.10.0`
- Kotlinx Serialization JSON `1.8.0`
- Robolectric `4.16.1` + JUnit 4 + Compose UI Test for automated tests

## Build & Installation

```bash
# Build Debug APK
gradle :app:assembleDebug

# Run Unit & Robolectric Tests
gradle :app:testDebugUnitTest
```

Output Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (installable via `adb install -r app/build/outputs/apk/debug/app-debug.apk` on Android 12+ / API 24+ devices).

Release APK signing requires `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` environment variables as configured in `app/build.gradle.kts`.

## Usage Workflow

1. Open **Workspace** and tap **Select Reference Video**.
2. Scrub, play/pause, step `-1/+1 Frame`, or enter a timestamp, then tap **Use Current Frame as Reference**.
3. Tap **Select Comparison Video**.
4. Set the **Pixel Difference Threshold** (`0–255`, default `25`) and expand **Advanced Options** if needed.
5. Tap **START COMPARISON** and monitor progress (Pause / Resume / Cancel supported).
6. Inspect frames in **Inspector** (Reference, Comparison, Abs Diff, Binary Mask, Color Overlay, Cumulative Map), tap timestamp rows to jump to frames, and tap **Export** to save PNG, MP4, CSV, JSON, or HTML outputs.

## Performance & Limitations

- CPU-only YUV decoding and pixel comparison scale with frame count and resolution; selecting a sampling interval (e.g. 500 ms) or lowering the processing resolution cap (`720p` / `960p`) in Settings improves speed and battery life on large videos.
- Android OS battery optimizations and foreground-service quotas (such as Android 15+ `dataSync` limits) restrict indefinite background execution.
- In this headless build environment without a physical ARM64 device or Android emulator, end-to-end hardware `MediaCodec` decoding of real device-recorded videos could not be executed on a live device; all core pixel math, alignment, cumulative tracking, export builders, Room persistence, WorkManager cancellation, unsupported format handling, and Compose UI navigation were verified via automated JVM and Robolectric tests.

## Testing Results

Executed `gradle :app:testDebugUnitTest`: **23 tests completed, 0 failed** (`BUILD SUCCESSFUL`).
- `PixelDiffEngineTest` (15 tests): identical images, single-pixel diff, threshold boundaries, RGB max-channel diff, resolution mismatch normalization, cumulative logical OR + GZIP round-trip, ROI-scoped cumulative percentage, ROI-scoped pixel diff masking, Circle/Ellipse & Freehand Rope polygon masks, distraction-isolated Freehand Rope dual-joint tracking, sub-pixel shift estimation (`±0.08 px`), Dual-Joint ROI isolation of piece-to-piece slip under shared camera vibration, region detection bounds/filtering, ZNCC image alignment & flat-image failure diagnostic, pipeline integration.
- `ExportAndFormatTest` (2 tests): timestamp parsing/validation, CSV/JSON/HTML report generation including single-video, ROI shape, and micro-motion telemetry.
- `ExampleRobolectricTest` (5 tests): app name resource, Compose UI navigation + single-video/ROI mode controls across tabs, corrupt/unsupported video handling, decoder failure exception handling, Room persistence (including `MicroMotionStats` round-trip) + WorkManager worker failure & cancellation bus.
- `ExampleUnitTest` (1 test): baseline unit test.
