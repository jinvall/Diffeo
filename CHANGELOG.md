# Changelog

## [1.3.0] - 2026-12-03
### Added
- **Diff Playback & Changed-Frames Control (`ResultsScreen`, `MainViewModel`):** Added Play/Pause, Prev/Next step, timeline scrubber, speed selector (`2 / 4 / 8 fps`), and `Changed Frames Only` filtering right below the inspection viewport while preserving zoom/pan across frame changes (`ZoomableImageViewport`).
- **Diff Pixels Only Isolation & Adjustable Buffer (`0–40 px`):** Added O(W×H) Chamfer `(2,3)` distance dilation (`PixelDiffEngine.buildBufferedMask`) and `Diff Pixels Only` + `Buffer Around Changed Pixels` controls in `ResultsScreen`, `SettingsScreen`, `CumulativeChangeMap`, and `ExportEngine` MP4 video exports.
- **Additional Tests:** Expanded suite to 25 passing unit & Robolectric tests.

## [1.2.0] - 2026-12-03
### Added
- **Optional Single-Video Source Mode:** Users can toggle **Single Video Scan** vs **Two Videos** in Workspace or Settings to compare a locked baseline frame against all frames in a single video without requiring a second recording.
- **Shape & Freehand Rope ROI Selection:** Added `RoiShapeType` (**Crop / Box**, **Circle / Oval**, and **Freehand Rope**) plus `RoiMaskHelper` rasterization so pixel diffs, cumulative maps, ZNCC sub-pixel tracking, overlays, and MP4 exports evaluate and outline only pixels inside the selected box, oval, or finger-drawn rope loop.
- **Additional Automated Tests:** Expanded suite to 23 passing unit & Robolectric tests.

## [1.1.0] - 2026-12-03
### Added
- **Region-of-Interest (ROI) & Butt-Joint Micro-Movement Mode:** Added `FULL_FRAME`, `SINGLE_ROI`, and `DUAL_JOINT_ROI` (`Joint (A vs B)`) modes in `WorkspaceScreen` and `SettingsScreen`.
- **Interactive ROI Overlay:** Added `RoiSelectorOverlay` for dragging and resizing Zone A (Cyan) and Zone B (Amber) over the reference frame, plus 1-tap `Split Vertical Joint (A | B)` and `Split Horizontal Joint` presets.
- **Sub-Pixel Displacement Engine (`MicroMotionAnalyzer`):** Added coarse-to-fine continuous bilinear ZNCC tracking (`0.25 -> 0.05 -> 0.015 px` stages) computing individual zone shifts and relative butt-joint slip `(dxB - dxA, dyB - dyA)` independent of shared camera vibration.
- **ROI-Scoped Diff & Visualization:** Scoped `PixelDiffEngine` and `CumulativeChangeMap` percentages to active ROI pixels, added `1x / 4x / 8x` Visual Gain amplification, rendered crisp ROI outlines on inspection/exported images & MP4s, and added peak micro-motion jump & `Micro-Motion` frame filtering in `ResultsScreen`.
- **Exports & Tests:** Added Zone A & relative joint micro-motion columns/summaries to CSV, JSON, and HTML exports, Room schema `v2` micro-motion persistence, and 4 new tests (21 total passing).

## [1.0.0] - 2026-12-03
### Added
- Complete native Android Jetpack Compose application (**Video Pixel Diff**).
- Storage Access Framework pickers for reference and comparison videos with metadata inspection and unsupported codec handling.
- Reference video player with play/pause, timeline scrubbing, single-frame stepping, manual timestamp jump, and baseline frame locking.
- CPU-only pixel comparison engine (`D(x,y) = max(|dR|, |dG|, |dB|) > threshold`), dimension normalization, optional ZNCC alignment, optional brightness normalization, and connected-component region detection.
- Cumulative change map with logical OR accumulation and first-detection timestamp tracking.
- WorkManager `dataSync` foreground processing with ETA, pause/resume checkpointing, and cancellation.
- Pinch-to-zoom/pan Results Inspector across 6 view modes plus timestamped frame navigation.
- SAF export suite: PNGs (abs diff, binary mask, color overlay, cumulative map), H.264 annotated MP4 video, CSV, JSON, and self-contained HTML report.
- Room-backed Analysis History and DataStore-backed Settings screen.
- Unit and Robolectric test suite (17 passing tests) and Debug APK build.
