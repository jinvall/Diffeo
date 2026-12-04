package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.NormalizedRect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "comparison_settings")

class SettingsDataStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val SINGLE_VIDEO_SOURCE = booleanPreferencesKey("single_video_source")
        val THRESHOLD = intPreferencesKey("threshold")
        val SCAN_EVERY_FRAME = booleanPreferencesKey("scan_every_frame")
        val SAMPLING_INTERVAL_MS = longPreferencesKey("sampling_interval_ms")
        val BRIGHTNESS_NORM = booleanPreferencesKey("brightness_norm")
        val IMAGE_ALIGNMENT = booleanPreferencesKey("image_alignment")
        val MIN_REGION_SIZE = intPreferencesKey("min_region_size")
        val REGION_SENSITIVITY = floatPreferencesKey("region_sensitivity")
        val MAX_DIMENSION = intPreferencesKey("max_dimension")
        val REGION_MODE = stringPreferencesKey("region_mode")
        val PRIMARY_ROI = stringPreferencesKey("primary_roi")
        val SECONDARY_ROI = stringPreferencesKey("secondary_roi")
        val SUBPIXEL_TRACKING = booleanPreferencesKey("subpixel_tracking")
        val MICRO_MOTION_THRESHOLD_PX = floatPreferencesKey("micro_motion_threshold_px")
        val NATIVE_RES_FOR_ROI = booleanPreferencesKey("native_res_for_roi")
        val ISOLATE_DIFF_PIXELS_ONLY = booleanPreferencesKey("isolate_diff_pixels_only")
        val DIFF_DISPLAY_BUFFER_PX = intPreferencesKey("diff_display_buffer_px")
    }

    val settingsFlow: Flow<ComparisonSettings> = context.settingsDataStore.data.map { prefs ->
        fromPrefs(prefs)
    }

    suspend fun updateSettings(transform: (ComparisonSettings) -> ComparisonSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = fromPrefs(prefs)
            val updated = transform(current).clamped()
            prefs[Keys.SINGLE_VIDEO_SOURCE] = updated.useSingleVideoSource
            prefs[Keys.THRESHOLD] = updated.threshold
            prefs[Keys.SCAN_EVERY_FRAME] = updated.scanEveryFrame
            prefs[Keys.SAMPLING_INTERVAL_MS] = updated.samplingIntervalMs
            prefs[Keys.BRIGHTNESS_NORM] = updated.enableBrightnessNormalization
            prefs[Keys.IMAGE_ALIGNMENT] = updated.enableImageAlignment
            prefs[Keys.MIN_REGION_SIZE] = updated.minRegionSizePixels
            prefs[Keys.REGION_SENSITIVITY] = updated.regionSensitivity
            prefs[Keys.MAX_DIMENSION] = updated.maxAnalysisDimension
            prefs[Keys.REGION_MODE] = updated.regionMode.name
            prefs[Keys.PRIMARY_ROI] = encodeRect(updated.primaryRoi)
            prefs[Keys.SECONDARY_ROI] = encodeRect(updated.secondaryRoi)
            prefs[Keys.SUBPIXEL_TRACKING] = updated.enableSubPixelTracking
            prefs[Keys.MICRO_MOTION_THRESHOLD_PX] = updated.microMotionThresholdPx
            prefs[Keys.NATIVE_RES_FOR_ROI] = updated.useNativeResolutionForRoi
            prefs[Keys.ISOLATE_DIFF_PIXELS_ONLY] = updated.isolateDiffPixelsOnly
            prefs[Keys.DIFF_DISPLAY_BUFFER_PX] = updated.diffDisplayBufferPx
        }
    }

    private fun fromPrefs(prefs: Preferences): ComparisonSettings {
        val mode = prefs[Keys.REGION_MODE]?.let {
            runCatching { AnalysisRegionMode.valueOf(it) }.getOrNull()
        } ?: AnalysisRegionMode.FULL_FRAME
        return ComparisonSettings(
            useSingleVideoSource = prefs[Keys.SINGLE_VIDEO_SOURCE] ?: false,
            threshold = prefs[Keys.THRESHOLD] ?: 25,
            scanEveryFrame = prefs[Keys.SCAN_EVERY_FRAME] ?: true,
            samplingIntervalMs = prefs[Keys.SAMPLING_INTERVAL_MS] ?: 500L,
            enableBrightnessNormalization = prefs[Keys.BRIGHTNESS_NORM] ?: false,
            enableImageAlignment = prefs[Keys.IMAGE_ALIGNMENT] ?: false,
            minRegionSizePixels = prefs[Keys.MIN_REGION_SIZE] ?: 25,
            regionSensitivity = prefs[Keys.REGION_SENSITIVITY] ?: 0.5f,
            maxAnalysisDimension = prefs[Keys.MAX_DIMENSION] ?: 960,
            regionMode = mode,
            primaryRoi = decodeRect(prefs[Keys.PRIMARY_ROI]) ?: NormalizedRect(0.20f, 0.25f, 0.48f, 0.75f),
            secondaryRoi = decodeRect(prefs[Keys.SECONDARY_ROI]) ?: NormalizedRect(0.52f, 0.25f, 0.80f, 0.75f),
            enableSubPixelTracking = prefs[Keys.SUBPIXEL_TRACKING] ?: true,
            microMotionThresholdPx = prefs[Keys.MICRO_MOTION_THRESHOLD_PX] ?: 0.25f,
            useNativeResolutionForRoi = prefs[Keys.NATIVE_RES_FOR_ROI] ?: true,
            isolateDiffPixelsOnly = prefs[Keys.ISOLATE_DIFF_PIXELS_ONLY] ?: false,
            diffDisplayBufferPx = prefs[Keys.DIFF_DISPLAY_BUFFER_PX] ?: 6
        ).clamped()
    }

    private fun encodeRect(r: NormalizedRect): String = json.encodeToString(r)

    private fun decodeRect(raw: String?): NormalizedRect? {
        if (raw.isNullOrBlank()) return null
        if (raw.trimStart().startsWith("{")) {
            return runCatching { json.decodeFromString<NormalizedRect>(raw).clamped() }.getOrNull()
        }
        val parts = raw.split(",")
        if (parts.size != 4) return null
        val l = parts[0].toFloatOrNull() ?: return null
        val t = parts[1].toFloatOrNull() ?: return null
        val r = parts[2].toFloatOrNull() ?: return null
        val b = parts[3].toFloatOrNull() ?: return null
        return NormalizedRect(l, t, r, b).clamped()
    }
}
