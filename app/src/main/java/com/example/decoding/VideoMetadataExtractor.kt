package com.example.decoding

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.VideoMetadata
import java.io.File

object VideoMetadataExtractor {

    fun extract(context: Context, uri: Uri): VideoMetadata {
        val displayName = resolveDisplayName(context, uri)
        val fileSize = resolveFileSize(context, uri)
        var durationMs = 0L
        var width = 0
        var height = 0
        var frameRate = 0f
        var mimeType = ""
        var codec = "Unknown"
        var rotation = 0

        val extractor = MediaExtractor()
        try {
            if (uri.scheme == "file" && uri.path != null) {
                extractor.setDataSource(uri.path!!)
            } else {
                extractor.setDataSource(context, uri, null)
            }
            val trackIndex = findVideoTrack(extractor)
            if (trackIndex < 0) {
                return VideoMetadata(
                    uriString = uri.toString(),
                    displayName = displayName,
                    durationMs = 0L,
                    width = 0,
                    height = 0,
                    frameRate = 0f,
                    codec = "None",
                    mimeType = "",
                    fileSizeBytes = fileSize,
                    isSupported = false,
                    supportError = "No video track found in this file."
                )
            }
            val format = extractor.getTrackFormat(trackIndex)
            mimeType = format.getString(MediaFormat.KEY_MIME) ?: ""
            width = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 0
            height = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 0
            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
            }
            if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                frameRate = runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }
                    .getOrElse { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
            }
            if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                rotation = format.getInteger(MediaFormat.KEY_ROTATION)
            }
            codec = formatCodecName(mimeType, format)
        } catch (e: Exception) {
            return VideoMetadata(
                uriString = uri.toString(),
                displayName = displayName,
                durationMs = 0L,
                width = 0,
                height = 0,
                frameRate = 0f,
                codec = "Unsupported",
                mimeType = "",
                fileSizeBytes = fileSize,
                isSupported = false,
                supportError = "Unable to open video container: ${e.message ?: "Unknown error"}"
            )
        } finally {
            runCatching { extractor.release() }
        }

        // Supplement missing metadata with MediaMetadataRetriever
        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme == "file" && uri.path != null) {
                retriever.setDataSource(uri.path!!)
            } else {
                retriever.setDataSource(context, uri)
            }
            if (durationMs <= 0L) {
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            }
            if (width <= 0 || height <= 0) {
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: width
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: height
            }
            if (rotation == 0) {
                rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
            }
            if (frameRate <= 0f) {
                frameRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                    ?.toFloatOrNull() ?: 30f
            }
        } catch (_: Exception) {
            // Best-effort supplemental extraction
        } finally {
            runCatching { retriever.release() }
        }

        val orientedWidth = if (rotation == 90 || rotation == 270) height else width
        val orientedHeight = if (rotation == 90 || rotation == 270) width else height

        val hasDecoder = hasSupportedDecoder(mimeType)
        val supportError = when {
            mimeType.isBlank() -> "Video MIME type could not be determined."
            !hasDecoder -> "No hardware or software decoder available on this device for $mimeType."
            orientedWidth <= 0 || orientedHeight <= 0 -> "Invalid video dimensions (${orientedWidth}x$orientedHeight)."
            durationMs <= 0L -> "Video reports zero or unknown duration."
            else -> null
        }

        return VideoMetadata(
            uriString = uri.toString(),
            displayName = displayName,
            durationMs = durationMs,
            width = orientedWidth,
            height = orientedHeight,
            frameRate = if (frameRate > 0f) frameRate else 30f,
            codec = codec,
            mimeType = mimeType,
            fileSizeBytes = fileSize,
            isSupported = supportError == null,
            supportError = supportError
        )
    }

    private fun findVideoTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("video/")) return i
        }
        return -1
    }

    private fun hasSupportedDecoder(mimeType: String): Boolean {
        if (mimeType.isBlank()) return false
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return list.codecInfos.any { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
        }
    }

    private fun formatCodecName(mimeType: String, format: MediaFormat): String {
        val base = when (mimeType.lowercase()) {
            "video/avc" -> "H.264 / AVC"
            "video/hevc" -> "H.265 / HEVC"
            "video/mp4v-es" -> "MPEG-4"
            "video/x-vnd.on2.vp8" -> "VP8"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/av01" -> "AV1"
            else -> mimeType.removePrefix("video/").uppercase()
        }
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val decoderName = runCatching { list.findDecoderForFormat(format) }.getOrNull()
        return if (!decoderName.isNullOrBlank()) "$base ($decoderName)" else base
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "file" && uri.path != null) {
            return File(uri.path!!).name
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "video.mp4"
    }

    private fun resolveFileSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "file" && uri.path != null) {
            return File(uri.path!!).length()
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else null
                } else null
            }
        }.getOrNull() ?: runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
    }
}
