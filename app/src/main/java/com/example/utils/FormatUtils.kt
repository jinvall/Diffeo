package com.example.utils

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object FormatUtils {
    fun formatTimestampMs(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val millis = safe % 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d.%03d", hours, minutes, seconds, millis)
        } else {
            String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
        }
    }

    fun formatShortDurationMs(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "Unknown"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatPixelCount(count: Int): String {
        return String.format(Locale.US, "%,d", count)
    }

    fun formatPercentage(pct: Double): String {
        return when {
            pct <= 0.0 -> "0.00%"
            pct < 0.01 -> "<0.01%"
            else -> String.format(Locale.US, "%.2f%%", pct)
        }
    }

    fun formatDateTime(epochMs: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return formatter.format(Date(epochMs))
    }

    fun parseTimestampInputMs(input: String): Long? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        // Support plain milliseconds if suffixed with ms, or seconds as float, or mm:ss(.mmm) / hh:mm:ss(.mmm)
        if (trimmed.endsWith("ms", ignoreCase = true)) {
            return trimmed.dropLast(2).trim().toLongOrNull()?.coerceAtLeast(0L)
        }
        val colonParts = trimmed.split(":")
        return when (colonParts.size) {
            1 -> {
                val secs = colonParts[0].toDoubleOrNull() ?: return null
                if (secs < 0.0) return null
                (secs * 1000.0).roundToInt().toLong()
            }
            2 -> {
                val mins = colonParts[0].toLongOrNull() ?: return null
                val secs = colonParts[1].toDoubleOrNull() ?: return null
                if (mins < 0 || secs < 0) return null
                ((mins * 60_000L) + (secs * 1000.0).roundToInt()).coerceAtLeast(0L)
            }
            3 -> {
                val hours = colonParts[0].toLongOrNull() ?: return null
                val mins = colonParts[1].toLongOrNull() ?: return null
                val secs = colonParts[2].toDoubleOrNull() ?: return null
                if (hours < 0 || mins < 0 || secs < 0) return null
                ((hours * 3_600_000L) + (mins * 60_000L) + (secs * 1000.0).roundToInt()).coerceAtLeast(0L)
            }
            else -> null
        }
    }
}
