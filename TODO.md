# TODO — Video Pixel Diff

## Completed
- [x] Project setup, custom adaptive launcher icon, bundled typography (`Space Grotesk`, `Inter`, `JetBrains Mono`), and Precision Optical Lab Material 3 theme
- [x] Domain models (`Models.kt`) and formatting/timestamp parsing (`FormatUtils.kt`)
- [x] Video metadata & codec support inspection (`VideoMetadataExtractor.kt`)
- [x] Incremental CPU `MediaExtractor` + `MediaCodec` decoder (`MediaCodecFrameDecoder.kt`)
- [x] Pixel comparison engine (`PixelDiffEngine.kt`, `DimensionNormalizer.kt`, `BrightnessNormalizer.kt`, `RegionDetector.kt`)
- [x] Coarse-to-fine ZNCC image alignment (`ImageAligner.kt`)
- [x] Cumulative change map with earliest-timestamp tracking and GZIP checkpoints (`CumulativeChangeMap.kt`)
- [x] Room persistence (`AnalysisDatabase.kt`, `AnalysisDao.kt`, `AnalysisRepository.kt`) and DataStore settings (`SettingsDataStore.kt`)
- [x] Bounded artifact storage (`ArtifactStorage.kt`)
- [x] WorkManager background runner (`VideoComparisonRunner.kt`, `VideoComparisonWorker.kt`, `AnalysisControlBus.kt`)
- [x] SAF export engine for PNG, annotated MP4 video, CSV, JSON, and HTML (`ExportEngine.kt`)
- [x] Adaptive Compose UI (`WorkspaceScreen.kt`, `ResultsScreen.kt`, `HistoryScreen.kt`, `SettingsScreen.kt`, `ZoomableImageViewport.kt`, `ReferenceVideoPreview.kt`)
- [x] Interactive ROI selection (`Full Frame`, `Selected Region`, `Joint (A vs B)`) with `Crop / Box`, `Circle / Oval`, and finger-drawn `Freehand Rope` shapes (`RoiSelectorOverlay.kt`, `RoiMaskHelper.kt`)
- [x] Optional Single-Video Source scan mode alongside Two-Video comparison (`WorkspaceScreen.kt`, `SettingsScreen.kt`, `VideoComparisonRunner.kt`)
- [x] Diff Playback transport, `Diff Pixels Only` isolation, `Changed Frames Only` filter, and `0–40 px` surrounding buffer (`ResultsScreen.kt`, `PixelDiffEngine.kt`, `ExportEngine.kt`)
- [x] Sub-pixel bilinear ZNCC micro-motion & dual butt-joint relative slip detector (`MicroMotionAnalyzer.kt`)
- [x] Automated unit and Robolectric tests (25 passing tests in `PixelDiffEngineTest.kt`, `ExportAndFormatTest.kt`, `ExampleRobolectricTest.kt`, `ExampleUnitTest.kt`)
- [x] Debug APK compilation (`app/build/outputs/apk/debug/app-debug.apk`)
- [x] Documentation (`README.md`, `OVERVIEW.md`, `TODO.md`, `CHANGELOG.md`)

## Pending / External Environment Requirements
- [ ] Configure upload/release keystore credentials (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) to sign a Release APK (`gradle :app:assembleRelease`)
- [ ] Run manual on-device verification with real MP4/MOV/MKV stationary-camera recordings on physical Android 12+ ARM64 hardware
