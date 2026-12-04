# Video Pixel Diff — Technical Overview

## System Architecture

Video Pixel Diff separates media decoding, pixel analysis, spatial alignment, persistence, background execution, reporting, and Compose UI into isolated modules:

1. **Decoding Layer (`com.example.decoding`)**
   - `VideoMetadataExtractor` inspects container tracks via `MediaExtractor`, supplements rotation/duration metadata via `MediaMetadataRetriever`, and verifies local decoder availability via `MediaCodecList`.
   - `MediaCodecFrameDecoder` decodes frames incrementally on CPU using `MediaExtractor` + `MediaCodec` (`COLOR_FormatYUV420Flexible` -> `Image` YUV_420_888 -> ARGB `IntArray`), reusing a single output pixel array across frames.

2. **Image Processing & Alignment (`com.example.processing`, `com.example.alignment`)**
   - `DimensionNormalizer`: Bilinear resampling when comparison video dimensions differ from the locked reference frame (or when capped by `maxAnalysisDimension` / native-resolution ROI mode).
   - `ImageAligner`: Coarse-to-fine ZNCC registration over luminance (`[-20, +20]` px) with explicit failure reporting when texture variance or correlation is insufficient.
   - `MicroMotionAnalyzer`: Coarse-to-fine continuous bilinear-interpolated ZNCC (`0.25 -> 0.05 -> 0.015 px` stages) tracking sub-pixel motion inside `SINGLE_ROI` or comparing Zone A vs Zone B (`DUAL_JOINT_ROI`) to isolate piece-to-piece joint slip `(dxB - dxA, dyB - dyA)`.
   - `BrightnessNormalizer`: Subsampled median-luminance gain adjustment clamped to `[0.65, 1.55]`.
   - `PixelDiffEngine`: Computes `D(x, y) = max(|R1 - R2|, |G1 - G2|, |B1 - B2|)` globally or restricted to active ROI boxes, generating raw diff arrays, binary masks, gain-amplified (`1x/4x/8x`) overlays, and crisp Cyan/Amber ROI borders.
   - `RegionDetector`: Preallocated-buffer iterative BFS connected-component labeling supporting 4-connectivity and 8-connectivity with configurable minimum pixel area.
   - `CumulativeChangeMap`: Logical OR pixel mask accumulation scoped to full frame or ROI denominator, plus per-pixel earliest detection timestamp tracking and GZIP checkpoint serialization.

3. **Persistence & Background Processing (`com.example.data`, `com.example.storage`, `com.example.workers`)**
   - Room (`v2`) stores run metadata (`analysis_runs`), per-frame statistics + micro-motion telemetry JSON (`frame_results`), and SAF export URIs (`export_records`).
   - `ArtifactStorage` saves the locked baseline PNG, GZIP cumulative map binary, cumulative preview PNGs (with ROI outlines when active), and capped compressed comparison snapshots in app-private storage.
   - `VideoComparisonWorker` runs `VideoComparisonRunner` inside WorkManager with `FOREGROUND_SERVICE_TYPE_DATA_SYNC`, supporting pause/resume checkpoints and cooperative cancellation.

4. **Reporting & UI (`com.example.reporting`, `com.example.ui`)**
   - `ExportEngine` writes PNGs, H.264 MP4 annotated videos (`MediaCodec` Surface + `MediaMuxer`), CSV, JSON, and self-contained HTML reports with micro-motion columns to SAF destinations.
   - Material 3 Jetpack Compose UI includes `RoiSelectorOverlay` for drag/resize ROI placement, `ZoomableImageViewport` with `1x/4x/8x` diff gain, `MicroMotionTelemetryCard`, and adaptive `NavigationBar`/`NavigationRail` shell.
