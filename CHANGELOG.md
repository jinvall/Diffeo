# Changelog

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
