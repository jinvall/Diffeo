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
import com.example.reporting.ExportEngine
import com.example.storage.ArtifactStorage
import com.example.utils.FormatUtils
import com.example.workers.AnalysisControlBus
import com.example.workers.VideoComparisonWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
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
        val comp = state.comparisonVideo
        val refTs = state.confirmedReferenceTimestampMs

        if (ref == null || !ref.isSupported) {
            _workspace.update { it.copy(errorMessage = "Please select a valid reference video.") }
            return
        }
        if (refTs == null) {
            _workspace.update { it.copy(errorMessage = "Please confirm a reference frame first.") }
            return
        }
        if (comp == null || !comp.isSupported) {
            _workspace.update { it.copy(errorMessage = "Please select a valid comparison video.") }
            return
        }

        val currentSettings = settings.value
        val name = state.analysisName.ifBlank { buildDefaultAnalysisName(ref.displayName, comp.displayName) }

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
        inspectRunJob = viewModelScope.launch {
            repository.observeRunDetail(analysisId).collectLatest { detail ->
                if (detail == null) return@collectLatest
                val dir = File(detail.artifactDirectoryPath)
                val refBmp = withContext(Dispatchers.IO) { artifactStorage.loadReferenceBitmap(dir) }
                val cumOverlayBmp = withContext(Dispatchers.IO) { artifactStorage.loadCumulativeOverlayBitmap(dir) }
                val cumMaskBmp = withContext(Dispatchers.IO) { artifactStorage.loadCumulativeMaskBitmap(dir) }

                val previousSelectedIdx = _inspector.value.selectedFrame?.frameIndex
                val selectedFrame = detail.frames.firstOrNull { it.frameIndex == previousSelectedIdx }
                    ?: detail.frames.maxByOrNull { it.changedPercentage }
                    ?: detail.frames.firstOrNull()

                _inspector.update {
                    it.copy(
                        selectedRunId = analysisId,
                        runDetail = detail,
                        selectedFrame = selectedFrame,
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
        val run = _inspector.value.runDetail ?: return
        _inspector.update { it.copy(selectedFrame = frame) }
        loadFrameVisualizations(run, frame)
    }

    fun setInspectionViewMode(mode: InspectionViewMode) {
        _inspector.update { it.copy(viewMode = mode) }
    }

    fun toggleChangedFramesFilter() {
        _inspector.update { it.copy(showChangedFramesOnly = !it.showChangedFramesOnly) }
    }

    fun toggleMicroMotionFilter() {
        _inspector.update { it.copy(showMicroMotionOnly = !it.showMicroMotionOnly) }
    }

    fun setDiffGainMultiplier(gain: Int) {
        val clamped = gain.coerceIn(1, 16)
        _inspector.update { it.copy(diffGainMultiplier = clamped) }
        val run = _inspector.value.runDetail ?: return
        val frame = _inspector.value.selectedFrame ?: return
        loadFrameVisualizations(run, frame)
    }

    fun toggleCumulativeBinaryMask() {
        _inspector.update { it.copy(showCumulativeBinaryMask = !it.showCumulativeBinaryMask) }
    }

    fun deleteHistoryRun(analysisId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_inspector.value.selectedRunId == analysisId) {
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

    fun exportAnnotatedVideo(destUri: Uri, suggestedName: String) {
        val run = _inspector.value.runDetail ?: return
        viewModelScope.launch {
            _inspector.update { it.copy(isExporting = true, exportProgress = 0f, exportFeedback = null) }
            val result = exportEngine.exportAnnotatedVideoToUri(run, destUri) { pct ->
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

    private fun loadFrameVisualizations(run: AnalysisRunDetail, frame: FrameDiffStats) {
        inspectFrameJob?.cancel()
        inspectFrameJob = viewModelScope.launch {
            _inspector.update { it.copy(isLoadingFrame = true, frameLoadNotice = null) }
            val dir = File(run.artifactDirectoryPath)
            val result = withContext(Dispatchers.IO) {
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

                val gain = _inspector.value.diffGainMultiplier
                val pipeline = FrameComparisonPipeline(refBuffer, run.settings)
                val processed = pipeline.processFrame(frame.frameIndex, frame.timestampMs, compBuffer)
                val absPixels = PixelDiffEngine.renderAbsoluteDiffPixels(processed.diffResult.rawDiffValues, gain)
                val maskPixels = PixelDiffEngine.renderBinaryMaskPixels(processed.diffResult.binaryMask)
                val overlayPixels = PixelDiffEngine.renderColorOverlayPixels(
                    processed.normalizedComparison.pixels,
                    processed.diffResult.rawDiffValues,
                    processed.diffResult.binaryMask,
                    gain
                )
                if (run.settings.regionMode != AnalysisRegionMode.FULL_FRAME) {
                    val primary = run.settings.primaryRoi.toPixelBounds(refBuffer.width, refBuffer.height)
                    val secondary = if (run.settings.regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
                        run.settings.secondaryRoi.toPixelBounds(refBuffer.width, refBuffer.height)
                    } else null
                    PixelDiffEngine.drawRoiBorders(absPixels, refBuffer.width, refBuffer.height, primary, secondary)
                    PixelDiffEngine.drawRoiBorders(overlayPixels, refBuffer.width, refBuffer.height, primary, secondary)
                }

                QuadBitmaps(
                    comparison = processed.normalizedComparison.toBitmap(),
                    absDiff = PixelBuffer(refBuffer.width, refBuffer.height, absPixels).toBitmap(),
                    binaryMask = PixelBuffer(refBuffer.width, refBuffer.height, maskPixels).toBitmap(),
                    colorOverlay = PixelBuffer(refBuffer.width, refBuffer.height, overlayPixels).toBitmap(),
                    notice = notice
                )
            }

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
