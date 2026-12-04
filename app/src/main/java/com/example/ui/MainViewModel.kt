package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AnalysisRepository
import com.example.data.SettingsDataStore
import com.example.decoding.MediaCodecFrameDecoder
import com.example.decoding.VideoMetadataExtractor
import com.example.domain.model.AnalysisProgress
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.AnalysisRunDetail
import com.example.domain.model.AnalysisStatus
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.FrameDiffStats
import com.example.domain.model.VideoMetadata
import com.example.processing.CumulativeChangeMap
import com.example.processing.DimensionNormalizer
import com.example.processing.FrameComparisonPipeline
import com.example.processing.PixelBuffer
import com.example.processing.PixelDiffEngine
import com.example.processing.RoiMaskHelper
import com.example.reporting.ExportEngine
import com.example.storage.ArtifactStorage
import com.example.utils.FormatUtils
import com.example.workers.AnalysisControlBus
import com.example.workers.VideoComparisonWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class InspectionViewMode(val label: String) {
    REFERENCE("Reference"),
    COMPARISON("Comparison"),
    ABSOLUTE_DIFF("Abs Diff"),
    BINARY_MASK("Mask"),
    COLOR_OVERLAY("Overlay"),
    CUMULATIVE_MAP("Cumulative")
}

data class WorkspaceUiState(
    val referenceVideo: VideoMetadata? = null,
    val comparisonVideo: VideoMetadata? = null,
    val referenceFrameTimestampsMs: List<Long> = emptyList(),
    val currentPreviewTimestampMs: Long = 0L,
    val currentPreviewBitmap: Bitmap? = null,
    val isDecodingPreview: Boolean = false,
    val isPlayingPreview: Boolean = false,
    val confirmedReferenceTimestampMs: Long? = null,
    val confirmedReferenceBitmap: Bitmap? = null,
    val analysisName: String = "",
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

data class InspectorUiState(
    val selectedRunId: Long? = null,
    val runDetail: AnalysisRunDetail? = null,
    val selectedFrame: FrameDiffStats? = null,
    val viewMode: InspectionViewMode = InspectionViewMode.COLOR_OVERLAY,
    val showChangedFramesOnly: Boolean = false,
    val showMicroMotionOnly: Boolean = false,
    val diffGainMultiplier: Int = 1,
    val showCumulativeBinaryMask: Boolean = false,
    val isolateDiffPixelsOnly: Boolean = false,
    val diffDisplayBufferPx: Int = 6,
    val isPlayingFrames: Boolean = false,
    val playbackFps: Float = 4f,
    val referenceBitmap: Bitmap? = null,
    val comparisonBitmap: Bitmap? = null,
    val absDiffBitmap: Bitmap? = null,
    val binaryMaskBitmap: Bitmap? = null,
    val colorOverlayBitmap: Bitmap? = null,
    val cumulativeOverlayBitmap: Bitmap? = null,
    val cumulativeMaskBitmap: Bitmap? = null,
    val isLoadingFrame: Boolean = false,
    val frameLoadNotice: String? = null,
    val isExporting: Boolean = false,
    val exportProgress: Float = 0f,
    val exportFeedback: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = AnalysisRepository.create(appContext)
    private val settingsDataStore = SettingsDataStore(appContext)
    private val artifactStorage = ArtifactStorage(appContext)
    private val exportEngine = ExportEngine(appContext, artifactStorage)

    val settings: StateFlow<ComparisonSettings> = settingsDataStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ComparisonSettings())

    val historyRuns: StateFlow<List<AnalysisRunDetail>> = repository.observeAllRuns()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProgress: StateFlow<AnalysisProgress?> = AnalysisControlBus.activeProgress

    private val _workspace = MutableStateFlow(WorkspaceUiState())
    val workspace: StateFlow<WorkspaceUiState> = _workspace.asStateFlow()

    private val _inspector = MutableStateFlow(InspectorUiState())
    val inspector: StateFlow<InspectorUiState> = _inspector.asStateFlow()

    private var previewDecodeJob: Job? = null
    private var inspectRunJob: Job? = null
    private var inspectFrameJob: Job? = null
    private var framePlaybackJob: Job? = null
    private var cumulativeRenderJob: Job? = null

    fun selectReferenceVideo(uri: Uri) {
        takeReadPermission(uri)
        viewModelScope.launch {
            _workspace.update {
                it.copy(
                    isDecodingPreview = true,
                    isPlayingPreview = false,
                    errorMessage = null,
                    statusMessage = "Inspecting reference video..."
                )
            }
            val meta = withContext(Dispatchers.IO) { VideoMetadataExtractor.extract(appContext, uri) }
            val timestamps = if (meta.isSupported) {
                withContext(Dispatchers.IO) { MediaCodecFrameDecoder.extractFrameTimestampsMs(appContext, uri) }
            } else emptyList()

            val initialTs = timestamps.firstOrNull() ?: 0L
            _workspace.update {
                it.copy(
                    referenceVideo = meta,
                    referenceFrameTimestampsMs = timestamps,
                    currentPreviewTimestampMs = initialTs,
                    confirmedReferenceTimestampMs = null,
                    confirmedReferenceBitmap = null,
                    isDecodingPreview = false,
                    statusMessage = if (meta.isSupported) "Reference video ready. Pick a baseline frame." else null,
                    errorMessage = meta.supportError
                )
            }
            if (meta.isSupported) {
                decodePreviewFrame(uri, initialTs)
            }
        }
    }

    fun selectComparisonVideo(uri: Uri) {
        takeReadPermission(uri)
        viewModelScope.launch {
            _workspace.update { it.copy(errorMessage = null, statusMessage = "Inspecting comparison video...") }
            val meta = withContext(Dispatchers.IO) { VideoMetadataExtractor.extract(appContext, uri) }
            val defaultName = buildDefaultAnalysisName(
                _workspace.value.referenceVideo?.displayName,
                meta.displayName
            )
            _workspace.update {
                it.copy(
                    comparisonVideo = meta,
                    analysisName = it.analysisName.ifBlank { defaultName },
                    statusMessage = if (meta.isSupported) "Comparison video ready." else null,
                    errorMessage = meta.supportError
                )
            }
        }
    }

    fun updateAnalysisName(name: String) {
        _workspace.update { it.copy(analysisName = name) }
    }

    fun togglePreviewPlayback() {
        val ref = _workspace.value.referenceVideo ?: return
        if (!ref.isSupported) return
        val nextPlay = !_workspace.value.isPlayingPreview
        _workspace.update { it.copy(isPlayingPreview = nextPlay) }
        if (!nextPlay) {
            decodePreviewFrame(Uri.parse(ref.uriString), _workspace.value.currentPreviewTimestampMs)
        }
    }

    fun onPlaybackPositionUpdate(ms: Long) {
        _workspace.update { it.copy(currentPreviewTimestampMs = ms) }
    }

    fun onPlaybackCompleted() {
        val ref = _workspace.value.referenceVideo ?: return
        _workspace.update { it.copy(isPlayingPreview = false) }
        decodePreviewFrame(Uri.parse(ref.uriString), _workspace.value.currentPreviewTimestampMs)
    }

    fun seekPreviewTimestamp(timestampMs: Long) {
        val ref = _workspace.value.referenceVideo ?: return
        val clamped = timestampMs.coerceIn(0L, ref.durationMs.coerceAtLeast(0L))
        _workspace.update { it.copy(isPlayingPreview = false, currentPreviewTimestampMs = clamped) }
        decodePreviewFrame(Uri.parse(ref.uriString), clamped)
    }

    fun stepPreviewFrame(deltaFrames: Int) {
        val state = _workspace.value
        val ref = state.referenceVideo ?: return
        val timestamps = state.referenceFrameTimestampsMs
        val nextTs = if (timestamps.isNotEmpty()) {
            val currentIdx = findNearestTimestampIndex(timestamps, state.currentPreviewTimestampMs)
            val targetIdx = (currentIdx + deltaFrames).coerceIn(0, timestamps.lastIndex)
            timestamps[targetIdx]
        } else {
            val stepMs = (1000f / ref.frameRate.coerceAtLeast(1f)).toLong().coerceAtLeast(16L)
            (state.currentPreviewTimestampMs + deltaFrames * stepMs).coerceIn(0L, ref.durationMs)
        }
        seekPreviewTimestamp(nextTs)
    }

    fun confirmCurrentFrameAsReference() {
        val state = _workspace.value
        val ref = state.referenceVideo ?: return
        if (!ref.isSupported) return
        viewModelScope.launch {
            _workspace.update { it.copy(isPlayingPreview = false, isDecodingPreview = true) }
            val ts = state.currentPreviewTimestampMs
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    MediaCodecFrameDecoder.decodeSingleFrame(appContext, Uri.parse(ref.uriString), ts)
                        .toBitmap()
                }.getOrNull()
            }
            if (bmp != null) {
                _workspace.update {
                    it.copy(
                        currentPreviewBitmap = bmp,
                        confirmedReferenceTimestampMs = ts,
                        confirmedReferenceBitmap = bmp,
                        isDecodingPreview = false,
                        statusMessage = "Reference frame locked at ${FormatUtils.formatTimestampMs(ts)}."
                    )
                }
            } else {
                _workspace.update {
                    it.copy(
                        isDecodingPreview = false,
                        errorMessage = "Could not decode reference frame at ${FormatUtils.formatTimestampMs(ts)}."
                    )
                }
            }
        }
    }

    fun startComparison(onRunCreated: (Long) -> Unit = {}) {
        val state = _workspace.value
        val ref = state.referenceVideo
        val refTs = state.confirmedReferenceTimestampMs
        val currentSettings = settings.value
        val comp = if (currentSettings.useSingleVideoSource) ref else state.comparisonVideo

        if (ref == null || !ref.isSupported) {
            _workspace.update { it.copy(errorMessage = "Please select a valid reference video.") }
            return
        }
        if (refTs == null) {
            _workspace.update { it.copy(errorMessage = "Please confirm a reference frame first.") }
            return
        }
        if (comp == null || !comp.isSupported) {
            _workspace.update { it.copy(errorMessage = "Please select a valid comparison video (or enable Single-Video Mode).") }
            return
        }

        val name = state.analysisName.ifBlank {
            if (currentSettings.useSingleVideoSource) {
                "${ref.displayName.substringBeforeLast('.').take(20)} (Single-Video)"
            } else {
                buildDefaultAnalysisName(ref.displayName, comp.displayName)
            }
        }

        viewModelScope.launch {
            val effectiveMaxDim = if (currentSettings.regionMode != AnalysisRegionMode.FULL_FRAME && currentSettings.useNativeResolutionForRoi) {
                maxOf(currentSettings.maxAnalysisDimension, 1920)
            } else {
                currentSettings.maxAnalysisDimension
            }
            val (targetW, targetH) = DimensionNormalizer.computeTargetDimensions(
                ref.width, ref.height, effectiveMaxDim
            )
            val analysisId = withContext(Dispatchers.IO) {
                val id = repository.createInitialRun(
                    analysisName = name,
                    referenceVideo = ref,
                    comparisonVideo = comp,
                    referenceTimestampMs = refTs,
                    analysisWidth = targetW,
                    analysisHeight = targetH,
                    settings = currentSettings
                )
                // Persist exact baseline reference image immediately
                val refBuf = MediaCodecFrameDecoder.decodeSingleFrame(
                    appContext, Uri.parse(ref.uriString), refTs, targetW, targetH
                )
                val refBmp = refBuf.toBitmap()
                artifactStorage.saveReferenceBitmap(artifactStorage.getAnalysisDir(id), refBmp)
                refBmp.recycle()
                id
            }

            VideoComparisonWorker.enqueue(appContext, analysisId)
            _workspace.update { it.copy(errorMessage = null, statusMessage = "Comparison started in background worker.") }
            openRunInInspector(analysisId)
            onRunCreated(analysisId)
        }
    }

    fun pauseActiveAnalysis(analysisId: Long) {
        AnalysisControlBus.requestPause(analysisId)
    }

    fun resumeAnalysis(analysisId: Long) {
        if (AnalysisControlBus.activeProgress.value?.analysisId == analysisId &&
            AnalysisControlBus.activeProgress.value?.status == AnalysisStatus.PAUSED
        ) {
            AnalysisControlBus.requestResume(analysisId)
        } else {
            VideoComparisonWorker.enqueue(appContext, analysisId)
        }
    }

    fun cancelAnalysis(analysisId: Long) {
        VideoComparisonWorker.cancel(appContext, analysisId)
    }

    fun updateSettings(transform: (ComparisonSettings) -> ComparisonSettings) {
        viewModelScope.launch {
            settingsDataStore.updateSettings(transform)
        }
    }

    fun resetSettingsToDefaults() {
        viewModelScope.launch {
            settingsDataStore.updateSettings { ComparisonSettings() }
        }
    }

    fun openRunInInspector(analysisId: Long) {
        inspectRunJob?.cancel()
        val switchingRun = _inspector.value.selectedRunId != analysisId
        if (switchingRun) {
            framePlaybackJob?.cancel()
        }
        inspectRunJob = viewModelScope.launch {
            repository.observeRunDetail(analysisId).collectLatest { detail ->
                if (detail == null) return@collectLatest
                val dir = File(detail.artifactDirectoryPath)
                val currentSettings = settings.value
                val isolate = if (switchingRun) currentSettings.isolateDiffPixelsOnly else _inspector.value.isolateDiffPixelsOnly
                val bufferPx = if (switchingRun) currentSettings.diffDisplayBufferPx else _inspector.value.diffDisplayBufferPx

                val refBmp = withContext(Dispatchers.IO) { artifactStorage.loadReferenceBitmap(dir) }
                val (cumOverlayBmp, cumMaskBmp) = loadOrRenderCumulativeBitmaps(detail, dir, isolate, bufferPx)

                val previousSelectedIdx = _inspector.value.selectedFrame?.frameIndex
                val selectedFrame = detail.frames.firstOrNull { it.frameIndex == previousSelectedIdx }
                    ?: detail.frames.maxByOrNull { it.changedPercentage }
                    ?: detail.frames.firstOrNull()

                _inspector.update {
                    it.copy(
                        selectedRunId = analysisId,
                        runDetail = detail,
                        selectedFrame = selectedFrame,
                        isolateDiffPixelsOnly = isolate,
                        diffDisplayBufferPx = bufferPx,
                        isPlayingFrames = if (switchingRun) false else it.isPlayingFrames,
                        referenceBitmap = refBmp,
                        cumulativeOverlayBitmap = cumOverlayBmp,
                        cumulativeMaskBitmap = cumMaskBmp
                    )
                }

                if (selectedFrame != null) {
                    loadFrameVisualizations(detail, selectedFrame)
                }
            }
        }
    }

    fun selectFrameForInspection(frame: FrameDiffStats) {
        stopFramePlayback()
        val run = _inspector.value.runDetail ?: return
        _inspector.update { it.copy(selectedFrame = frame) }
        loadFrameVisualizations(run, frame)
    }

    fun setInspectionViewMode(mode: InspectionViewMode) {
        if (mode == InspectionViewMode.REFERENCE || mode == InspectionViewMode.CUMULATIVE_MAP) {
            stopFramePlayback()
        }
        _inspector.update { it.copy(viewMode = mode) }
    }

    fun toggleChangedFramesFilter() {
        _inspector.update { it.copy(showChangedFramesOnly = !it.showChangedFramesOnly) }
    }

    fun toggleMicroMotionFilter() {
        _inspector.update { it.copy(showMicroMotionOnly = !it.showMicroMotionOnly) }
    }

    fun toggleIsolateDiffPixelsOnly() {
        val next = !_inspector.value.isolateDiffPixelsOnly
        _inspector.update { it.copy(isolateDiffPixelsOnly = next) }
        viewModelScope.launch {
            settingsDataStore.updateSettings { it.copy(isolateDiffPixelsOnly = next) }
        }
        val run = _inspector.value.runDetail ?: return
        refreshCumulativeBitmaps(run)
        val frame = _inspector.value.selectedFrame ?: return
        if (!_inspector.value.isPlayingFrames) {
            loadFrameVisualizations(run, frame)
        }
    }

    fun setDiffDisplayBufferPx(bufferPx: Int) {
        val clamped = bufferPx.coerceIn(0, 40)
        if (_inspector.value.diffDisplayBufferPx == clamped) return
        _inspector.update { it.copy(diffDisplayBufferPx = clamped) }
        viewModelScope.launch {
            settingsDataStore.updateSettings { it.copy(diffDisplayBufferPx = clamped) }
        }
        val run = _inspector.value.runDetail ?: return
        refreshCumulativeBitmaps(run)
        val frame = _inspector.value.selectedFrame ?: return
        if (!_inspector.value.isPlayingFrames) {
            loadFrameVisualizations(run, frame)
        }
    }

    fun setPlaybackFps(fps: Float) {
        _inspector.update { it.copy(playbackFps = fps.coerceIn(1f, 12f)) }
    }

    fun stepInspectorFrame(delta: Int) {
        stopFramePlayback()
        val state = _inspector.value
        val run = state.runDetail ?: return
        val frames = getFilteredFrames(run, state)
        if (frames.isEmpty()) return
        val currentIdx = frames.indexOfFirst { it.frameIndex == state.selectedFrame?.frameIndex }
        val targetIdx = if (currentIdx < 0) 0 else (currentIdx + delta).coerceIn(0, frames.lastIndex)
        val targetFrame = frames[targetIdx]
        _inspector.update { it.copy(selectedFrame = targetFrame) }
        loadFrameVisualizations(run, targetFrame)
    }

    fun toggleFramePlayback() {
        if (_inspector.value.isPlayingFrames) {
            stopFramePlayback()
            return
        }
        val initialState = _inspector.value
        val run = initialState.runDetail ?: return
        val initialFrames = getFilteredFrames(run, initialState)
        if (initialFrames.isEmpty()) {
            _inspector.update { it.copy(frameLoadNotice = "No matching frames to play with the current filter.") }
            return
        }

        // If user is currently on Reference or Cumulative tab, switch automatically to Overlay so motion plays immediately
        val activeMode = if (initialState.viewMode == InspectionViewMode.REFERENCE ||
            initialState.viewMode == InspectionViewMode.CUMULATIVE_MAP
        ) {
            InspectionViewMode.COLOR_OVERLAY
        } else {
            initialState.viewMode
        }

        inspectFrameJob?.cancel()
        framePlaybackJob?.cancel()
        _inspector.update { it.copy(isPlayingFrames = true, viewMode = activeMode, frameLoadNotice = null) }

        framePlaybackJob = viewModelScope.launch {
            try {
                while (isActive && _inspector.value.isPlayingFrames) {
                    val curState = _inspector.value
                    val curRun = curState.runDetail ?: break
                    val frames = getFilteredFrames(curRun, curState)
                    if (frames.isEmpty()) break

                    val curIdx = frames.indexOfFirst { it.frameIndex == curState.selectedFrame?.frameIndex }
                    val nextIdx = if (curIdx < 0) 0 else (curIdx + 1) % frames.size
                    val nextFrame = frames[nextIdx]

                    val rendered = renderFrameVisualizationsSuspend(
                        run = curRun,
                        frame = nextFrame,
                        gain = curState.diffGainMultiplier,
                        isolateDiffOnly = curState.isolateDiffPixelsOnly,
                        bufferPx = curState.diffDisplayBufferPx
                    )

                    if (!isActive || !_inspector.value.isPlayingFrames) break
                    if (rendered != null) {
                        _inspector.update {
                            it.copy(
                                selectedFrame = nextFrame,
                                comparisonBitmap = rendered.comparison ?: it.comparisonBitmap,
                                absDiffBitmap = rendered.absDiff ?: it.absDiffBitmap,
                                binaryMaskBitmap = rendered.binaryMask ?: it.binaryMaskBitmap,
                                colorOverlayBitmap = rendered.colorOverlay ?: it.colorOverlayBitmap,
                                isLoadingFrame = false,
                                frameLoadNotice = rendered.notice
                            )
                        }
                    } else {
                        _inspector.update { it.copy(selectedFrame = nextFrame, isLoadingFrame = false) }
                    }

                    val frameDelayMs = (1000f / _inspector.value.playbackFps.coerceIn(1f, 12f))
                        .toLong()
                        .coerceIn(80L, 1200L)
                    delay(frameDelayMs)
                }
            } finally {
                _inspector.update { it.copy(isPlayingFrames = false) }
            }
        }
    }

    fun stopFramePlayback() {
        framePlaybackJob?.cancel()
        framePlaybackJob = null
        if (_inspector.value.isPlayingFrames) {
            _inspector.update { it.copy(isPlayingFrames = false) }
        }
    }

    fun setDiffGainMultiplier(gain: Int) {
        val clamped = gain.coerceIn(1, 16)
        _inspector.update { it.copy(diffGainMultiplier = clamped) }
        val run = _inspector.value.runDetail ?: return
        val frame = _inspector.value.selectedFrame ?: return
        if (!_inspector.value.isPlayingFrames) {
            loadFrameVisualizations(run, frame)
        }
    }

    fun toggleCumulativeBinaryMask() {
        _inspector.update { it.copy(showCumulativeBinaryMask = !it.showCumulativeBinaryMask) }
    }

    fun deleteHistoryRun(analysisId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_inspector.value.selectedRunId == analysisId) {
                stopFramePlayback()
                _inspector.update { InspectorUiState() }
            }
            repository.deleteRun(analysisId)
        }
    }

    fun clearExportFeedback() {
        _inspector.update { it.copy(exportFeedback = null) }
    }

    fun clearWorkspaceMessages() {
        _workspace.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun checkVideoAccessibility(uriString: String): Boolean {
        return runCatching {
            appContext.contentResolver.openFileDescriptor(Uri.parse(uriString), "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    fun exportCurrentBitmapPng(formatLabel: String, bitmap: Bitmap?, destUri: Uri, suggestedName: String) {
        val run = _inspector.value.runDetail ?: return
        if (bitmap == null) {
            _inspector.update { it.copy(exportFeedback = "No image available to export for $formatLabel.") }
            return
        }
        viewModelScope.launch {
            _inspector.update { it.copy(isExporting = true, exportFeedback = null) }
            val result = exportEngine.exportPngToUri(bitmap, destUri)
            result.onSuccess {
                repository.recordExport(run.id, formatLabel, suggestedName, destUri.toString())
            }
            _inspector.update {
                it.copy(
                    isExporting = false,
                    exportFeedback = if (result.isSuccess) "Exported $formatLabel PNG." else "Export failed: ${result.exceptionOrNull()?.message}"
                )
            }
        }
    }

    fun exportCsv(destUri: Uri, suggestedName: String) {
        val run = _inspector.value.runDetail ?: return
        viewModelScope.launch {
            _inspector.update { it.copy(isExporting = true, exportFeedback = null) }
            val result = exportEngine.exportCsvToUri(run, destUri)
            result.onSuccess {
                repository.recordExport(run.id, "CSV", suggestedName, destUri.toString())
            }
            _inspector.update {
                it.copy(
                    isExporting = false,
                    exportFeedback = if (result.isSuccess) "Exported CSV statistics." else "CSV export failed: ${result.exceptionOrNull()?.message}"
                )
            }
        }
    }

    fun exportJson(destUri: Uri, suggestedName: String) {
        val run = _inspector.value.runDetail ?: return
        viewModelScope.launch {
            _inspector.update { it.copy(isExporting = true, exportFeedback = null) }
            val result = exportEngine.exportJsonToUri(run, destUri)
            result.onSuccess {
                repository.recordExport(run.id, "JSON", suggestedName, destUri.toString())
            }
            _inspector.update {
                it.copy(
                    isExporting = false,
                    exportFeedback = if (result.isSuccess) "Exported JSON analysis data." else "JSON export failed: ${result.exceptionOrNull()?.message}"
                )
            }
        }
    }

    fun exportHtml(destUri: Uri, suggestedName: String) {
        val state = _inspector.value
        val run = state.runDetail ?: return
        viewModelScope.launch {
            _inspector.update { it.copy(isExporting = true, exportFeedback = null) }
            val result = exportEngine.exportHtmlToUri(run, state.colorOverlayBitmap, destUri)
            result.onSuccess {
                repository.recordExport(run.id, "HTML", suggestedName, destUri.toString())
            }
            _inspector.update {
                it.copy(
                    isExporting = false,
                    exportFeedback = if (result.isSuccess) "Exported self-contained HTML report." else "HTML export failed: ${result.exceptionOrNull()?.message}"
                )
            }
        }
    }

    fun exportAnnotatedVideo(
        destUri: Uri,
        suggestedName: String,
        onlyChangedFrames: Boolean = _inspector.value.showChangedFramesOnly
    ) {
        val state = _inspector.value
        val run = state.runDetail ?: return
        viewModelScope.launch {
            _inspector.update { it.copy(isExporting = true, exportProgress = 0f, exportFeedback = null) }
            val result = exportEngine.exportAnnotatedVideoToUri(
                run = run,
                destUri = destUri,
                isolateDiffOnly = state.isolateDiffPixelsOnly,
                diffBufferPx = state.diffDisplayBufferPx,
                gainMultiplier = state.diffGainMultiplier,
                onlyChangedFrames = onlyChangedFrames
            ) { pct ->
                _inspector.update { it.copy(exportProgress = pct) }
            }
            result.onSuccess {
                repository.recordExport(run.id, "MP4 Video", suggestedName, destUri.toString())
            }
            _inspector.update {
                it.copy(
                    isExporting = false,
                    exportProgress = 0f,
                    exportFeedback = if (result.isSuccess) "Exported annotated MP4 video." else "Video export failed: ${result.exceptionOrNull()?.message}"
                )
            }
        }
    }

    private fun getFilteredFrames(run: AnalysisRunDetail, state: InspectorUiState): List<FrameDiffStats> {
        return run.frames.filter { frame ->
            val passChanged = !state.showChangedFramesOnly || frame.changedPixels > 0
            val passMicro = !state.showMicroMotionOnly || (frame.microMotion?.microMovementDetected == true)
            passChanged && passMicro
        }
    }

    private fun refreshCumulativeBitmaps(run: AnalysisRunDetail) {
        cumulativeRenderJob?.cancel()
        val isolate = _inspector.value.isolateDiffPixelsOnly
        val bufferPx = _inspector.value.diffDisplayBufferPx
        cumulativeRenderJob = viewModelScope.launch {
            val (cumOverlayBmp, cumMaskBmp) = loadOrRenderCumulativeBitmaps(
                detail = run,
                dir = File(run.artifactDirectoryPath),
                isolateDiffOnly = isolate,
                bufferPx = bufferPx
            )
            _inspector.update {
                it.copy(
                    cumulativeOverlayBitmap = cumOverlayBmp ?: it.cumulativeOverlayBitmap,
                    cumulativeMaskBitmap = cumMaskBmp ?: it.cumulativeMaskBitmap
                )
            }
        }
    }

    private suspend fun loadOrRenderCumulativeBitmaps(
        detail: AnalysisRunDetail,
        dir: File,
        isolateDiffOnly: Boolean,
        bufferPx: Int
    ): Pair<Bitmap?, Bitmap?> = withContext(Dispatchers.IO) {
        if (!isolateDiffOnly) {
            return@withContext artifactStorage.loadCumulativeOverlayBitmap(dir) to
                artifactStorage.loadCumulativeMaskBitmap(dir)
        }
        val evalPx = RoiMaskHelper.computeEvaluatedPixelCount(detail.analysisWidth, detail.analysisHeight, detail.settings)
        val map = artifactStorage.loadCumulativeMap(dir, evalPx)
        val refBuf = artifactStorage.loadReferenceBuffer(dir)
        if (map == null || refBuf == null) {
            return@withContext artifactStorage.loadCumulativeOverlayBitmap(dir) to
                artifactStorage.loadCumulativeMaskBitmap(dir)
        }
        val maxTs = (detail.frames.lastOrNull()?.timestampMs ?: 1L).coerceAtLeast(1L)
        val overlayPixels = map.renderCumulativeOverlayPixels(
            referencePixels = refBuf.pixels,
            maxTimestampMs = maxTs,
            isolateDiffOnly = true,
            bufferPx = bufferPx
        )
        val maskPixels = map.renderCumulativeBinaryPixels(
            isolateDiffOnly = true,
            bufferPx = bufferPx
        )
        if (detail.settings.regionMode != AnalysisRegionMode.FULL_FRAME) {
            RoiMaskHelper.drawSettingsShapeBorders(overlayPixels, map.width, map.height, detail.settings)
        }
        val overlayBmp = PixelBuffer(map.width, map.height, overlayPixels).toBitmap()
        val maskBmp = PixelBuffer(map.width, map.height, maskPixels).toBitmap()
        overlayBmp to maskBmp
    }

    private fun loadFrameVisualizations(run: AnalysisRunDetail, frame: FrameDiffStats) {
        inspectFrameJob?.cancel()
        inspectFrameJob = viewModelScope.launch {
            _inspector.update { it.copy(isLoadingFrame = true, frameLoadNotice = null) }
            val state = _inspector.value
            val result = renderFrameVisualizationsSuspend(
                run = run,
                frame = frame,
                gain = state.diffGainMultiplier,
                isolateDiffOnly = state.isolateDiffPixelsOnly,
                bufferPx = state.diffDisplayBufferPx
            )

            if (result != null) {
                _inspector.update {
                    it.copy(
                        comparisonBitmap = result.comparison,
                        absDiffBitmap = result.absDiff,
                        binaryMaskBitmap = result.binaryMask,
                        colorOverlayBitmap = result.colorOverlay,
                        isLoadingFrame = false,
                        frameLoadNotice = result.notice
                    )
                }
            } else {
                _inspector.update {
                    it.copy(
                        isLoadingFrame = false,
                        frameLoadNotice = "Reference artifact unavailable."
                    )
                }
            }
        }
    }

    private suspend fun renderFrameVisualizationsSuspend(
        run: AnalysisRunDetail,
        frame: FrameDiffStats,
        gain: Int,
        isolateDiffOnly: Boolean,
        bufferPx: Int
    ): QuadBitmaps? = withContext(Dispatchers.IO) {
        val dir = File(run.artifactDirectoryPath)
        val refBuffer = artifactStorage.loadReferenceBuffer(dir) ?: return@withContext null
        var notice: String? = null
        val compBuffer = artifactStorage.loadFrameComparisonSnapshot(dir, frame.frameIndex)
            ?: runCatching {
                MediaCodecFrameDecoder.decodeSingleFrame(
                    appContext,
                    Uri.parse(run.comparisonVideo.uriString),
                    frame.timestampMs,
                    refBuffer.width,
                    refBuffer.height
                )
            }.onFailure { err ->
                notice = "Original comparison video unavailable (${err.message ?: "permission revoked"}); cached snapshots remain viewable."
            }.getOrNull()

        if (compBuffer == null) {
            return@withContext QuadBitmaps(null, null, null, null, notice)
        }

        val pipeline = FrameComparisonPipeline(refBuffer, run.settings)
        val processed = pipeline.processFrame(frame.frameIndex, frame.timestampMs, compBuffer)
        val compPixels = PixelDiffEngine.renderComparisonIsolatedPixels(
            comparisonPixels = processed.normalizedComparison.pixels,
            binaryMask = processed.diffResult.binaryMask,
            width = refBuffer.width,
            height = refBuffer.height,
            isolateDiffOnly = isolateDiffOnly,
            bufferPx = bufferPx
        )
        val absPixels = PixelDiffEngine.renderAbsoluteDiffPixels(
            rawDiffValues = processed.diffResult.rawDiffValues,
            gainMultiplier = gain,
            binaryMask = processed.diffResult.binaryMask,
            width = refBuffer.width,
            height = refBuffer.height,
            isolateDiffOnly = isolateDiffOnly,
            bufferPx = bufferPx
        )
        val maskPixels = PixelDiffEngine.renderBinaryMaskPixels(
            binaryMask = processed.diffResult.binaryMask,
            width = refBuffer.width,
            height = refBuffer.height,
            isolateDiffOnly = isolateDiffOnly,
            bufferPx = bufferPx
        )
        val overlayPixels = PixelDiffEngine.renderColorOverlayPixels(
            comparisonPixels = processed.normalizedComparison.pixels,
            rawDiffValues = processed.diffResult.rawDiffValues,
            binaryMask = processed.diffResult.binaryMask,
            gainMultiplier = gain,
            width = refBuffer.width,
            height = refBuffer.height,
            isolateDiffOnly = isolateDiffOnly,
            bufferPx = bufferPx
        )
        if (run.settings.regionMode != AnalysisRegionMode.FULL_FRAME) {
            if (isolateDiffOnly) {
                RoiMaskHelper.drawSettingsShapeBorders(compPixels, refBuffer.width, refBuffer.height, run.settings)
            }
            RoiMaskHelper.drawSettingsShapeBorders(absPixels, refBuffer.width, refBuffer.height, run.settings)
            RoiMaskHelper.drawSettingsShapeBorders(overlayPixels, refBuffer.width, refBuffer.height, run.settings)
        }

        QuadBitmaps(
            comparison = PixelBuffer(refBuffer.width, refBuffer.height, compPixels).toBitmap(),
            absDiff = PixelBuffer(refBuffer.width, refBuffer.height, absPixels).toBitmap(),
            binaryMask = PixelBuffer(refBuffer.width, refBuffer.height, maskPixels).toBitmap(),
            colorOverlay = PixelBuffer(refBuffer.width, refBuffer.height, overlayPixels).toBitmap(),
            notice = notice
        )
    }

    private fun decodePreviewFrame(uri: Uri, timestampMs: Long) {
        previewDecodeJob?.cancel()
        previewDecodeJob = viewModelScope.launch {
            _workspace.update { it.copy(isDecodingPreview = true) }
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    MediaCodecFrameDecoder.decodeSingleFrame(appContext, uri, timestampMs, 720, 405).toBitmap()
                }.getOrNull()
            }
            _workspace.update {
                it.copy(
                    currentPreviewBitmap = bmp ?: it.currentPreviewBitmap,
                    isDecodingPreview = false
                )
            }
        }
    }

    private fun takeReadPermission(uri: Uri) {
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private fun findNearestTimestampIndex(sortedList: List<Long>, targetMs: Long): Int {
        val idx = sortedList.binarySearch(targetMs)
        return if (idx >= 0) idx else (-idx - 1).coerceIn(0, sortedList.lastIndex)
    }

    private fun buildDefaultAnalysisName(refName: String?, compName: String): String {
        val left = refName?.substringBeforeLast('.')?.take(16) ?: "Ref"
        val right = compName.substringBeforeLast('.').take(16)
        return "$left vs $right"
    }

    private data class QuadBitmaps(
        val comparison: Bitmap?,
        val absDiff: Bitmap?,
        val binaryMask: Bitmap?,
        val colorOverlay: Bitmap?,
        val notice: String?
    )
}
