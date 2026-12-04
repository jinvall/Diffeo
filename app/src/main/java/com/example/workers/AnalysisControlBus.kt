package com.example.workers

import com.example.domain.model.AnalysisProgress
import com.example.domain.model.AnalysisStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * In-process coordinator for live progress, pause/resume, and cancellation across UI and WorkManager.
 */
object AnalysisControlBus {
    private val _activeProgress = MutableStateFlow<AnalysisProgress?>(null)
    val activeProgress: StateFlow<AnalysisProgress?> = _activeProgress.asStateFlow()

    private val pausedFlags = ConcurrentHashMap<Long, MutableStateFlow<Boolean>>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<Long>()

    fun publishProgress(progress: AnalysisProgress) {
        _activeProgress.value = progress
    }

    fun clearActiveProgress() {
        _activeProgress.value = null
    }

    fun requestPause(analysisId: Long) {
        pausedFlags.getOrPut(analysisId) { MutableStateFlow(false) }.value = true
        val current = _activeProgress.value
        if (current != null && current.analysisId == analysisId && current.status == AnalysisStatus.RUNNING) {
            _activeProgress.value = current.copy(status = AnalysisStatus.PAUSED)
        }
    }

    fun requestResume(analysisId: Long) {
        pausedFlags.getOrPut(analysisId) { MutableStateFlow(false) }.value = false
        val current = _activeProgress.value
        if (current != null && current.analysisId == analysisId && current.status == AnalysisStatus.PAUSED) {
            _activeProgress.value = current.copy(status = AnalysisStatus.RUNNING)
        }
    }

    fun requestCancel(analysisId: Long) {
        cancelledIds.add(analysisId)
        pausedFlags[analysisId]?.value = false
    }

    fun resetFlags(analysisId: Long) {
        cancelledIds.remove(analysisId)
        pausedFlags.remove(analysisId)
    }

    fun isCancelled(analysisId: Long): Boolean = cancelledIds.contains(analysisId)

    fun isPaused(analysisId: Long): Boolean = pausedFlags[analysisId]?.value == true

    suspend fun awaitWhilePaused(analysisId: Long, onStatePoll: suspend (Boolean) -> Unit = {}) {
        val flag = pausedFlags.getOrPut(analysisId) { MutableStateFlow(false) }
        if (flag.value) {
            onStatePoll(true)
            while (flag.value && !cancelledIds.contains(analysisId)) {
                delay(150L)
            }
            onStatePoll(false)
        }
    }
}
