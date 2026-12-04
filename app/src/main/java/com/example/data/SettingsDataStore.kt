package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.ComparisonSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "comparison_settings")

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val THRESHOLD = intPreferencesKey("threshold")
        val SCAN_EVERY_FRAME = booleanPreferencesKey("scan_every_frame")
        val SAMPLING_INTERVAL_MS = longPreferencesKey("sampling_interval_ms")
        val BRIGHTNESS_NORM = booleanPreferencesKey("brightness_norm")
        val IMAGE_ALIGNMENT = booleanPreferencesKey("image_alignment")
        val MIN_REGION_SIZE = intPreferencesKey("min_region_size")
        val REGION_SENSITIVITY = floatPreferencesKey("region_sensitivity")
        val MAX_DIMENSION = intPreferencesKey("max_dimension")
    }

    val settingsFlow: Flow<ComparisonSettings> = context.settingsDataStore.data.map { prefs ->
        ComparisonSettings(
            threshold = prefs[Keys.THRESHOLD] ?: 25,
            scanEveryFrame = prefs[Keys.SCAN_EVERY_FRAME] ?: true,
            samplingIntervalMs = prefs[Keys.SAMPLING_INTERVAL_MS] ?: 500L,
            enableBrightnessNormalization = prefs[Keys.BRIGHTNESS_NORM] ?: false,
            enableImageAlignment = prefs[Keys.IMAGE_ALIGNMENT] ?: false,
            minRegionSizePixels = prefs[Keys.MIN_REGION_SIZE] ?: 25,
            regionSensitivity = prefs[Keys.REGION_SENSITIVITY] ?: 0.5f,
            maxAnalysisDimension = prefs[Keys.MAX_DIMENSION] ?: 960
        ).clamped()
    }

    suspend fun updateSettings(transform: (ComparisonSettings) -> ComparisonSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = ComparisonSettings(
                threshold = prefs[Keys.THRESHOLD] ?: 25,
                scanEveryFrame = prefs[Keys.SCAN_EVERY_FRAME] ?: true,
                samplingIntervalMs = prefs[Keys.SAMPLING_INTERVAL_MS] ?: 500L,
                enableBrightnessNormalization = prefs[Keys.BRIGHTNESS_NORM] ?: false,
                enableImageAlignment = prefs[Keys.IMAGE_ALIGNMENT] ?: false,
                minRegionSizePixels = prefs[Keys.MIN_REGION_SIZE] ?: 25,
                regionSensitivity = prefs[Keys.REGION_SENSITIVITY] ?: 0.5f,
                maxAnalysisDimension = prefs[Keys.MAX_DIMENSION] ?: 960
            )
            val updated = transform(current).clamped()
            prefs[Keys.THRESHOLD] = updated.threshold
            prefs[Keys.SCAN_EVERY_FRAME] = updated.scanEveryFrame
            prefs[Keys.SAMPLING_INTERVAL_MS] = updated.samplingIntervalMs
            prefs[Keys.BRIGHTNESS_NORM] = updated.enableBrightnessNormalization
            prefs[Keys.IMAGE_ALIGNMENT] = updated.enableImageAlignment
            prefs[Keys.MIN_REGION_SIZE] = updated.minRegionSizePixels
            prefs[Keys.REGION_SENSITIVITY] = updated.regionSensitivity
            prefs[Keys.MAX_DIMENSION] = updated.maxAnalysisDimension
        }
    }
}
