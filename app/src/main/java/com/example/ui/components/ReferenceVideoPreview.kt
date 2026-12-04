package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.utils.FormatUtils
import kotlinx.coroutines.delay

/**
 * Dual-mode Reference Video Preview:
 * - When playing: streams smoothly via MediaPlayer onto a TextureView and emits live playback ms.
 * - When paused / stepping / seeking: displays the exact decoded PixelBuffer Bitmap for the chosen timestamp.
 */
@Composable
fun ReferenceVideoPreview(
    videoUriString: String,
    videoWidth: Int,
    videoHeight: Int,
    currentTimestampMs: Long,
    isPlaying: Boolean,
    previewBitmap: Bitmap?,
    isDecodingFrame: Boolean,
    onPlaybackPositionUpdate: (Long) -> Unit,
    onPlaybackCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val aspect = if (videoWidth > 0 && videoHeight > 0) {
        (videoWidth.toFloat() / videoHeight.toFloat()).coerceIn(0.5f, 2.5f)
    } else 16f / 9f

    var mediaPlayer by remember(videoUriString) { mutableStateOf<MediaPlayer?>(null) }
    var surfaceReady by remember(videoUriString) { mutableStateOf(false) }

    DisposableEffect(videoUriString) {
        onDispose {
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            mediaPlayer = null
        }
    }

    LaunchedEffect(isPlaying, mediaPlayer, surfaceReady) {
        val player = mediaPlayer ?: return@LaunchedEffect
        if (!surfaceReady) return@LaunchedEffect
        if (isPlaying) {
            runCatching {
                player.seekTo(currentTimestampMs.toInt())
                player.start()
            }
            while (isPlaying) {
                runCatching {
                    if (player.isPlaying) {
                        onPlaybackPositionUpdate(player.currentPosition.toLong())
                    }
                }
                delay(65L)
            }
        } else {
            runCatching {
                if (player.isPlaying) {
                    player.pause()
                    onPlaybackPositionUpdate(player.currentPosition.toLong())
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(MaterialTheme.shapes.large)
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (isPlaying) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                val mp = MediaPlayer()
                                runCatching {
                                    mp.setDataSource(ctx, Uri.parse(videoUriString))
                                    mp.setSurface(Surface(st))
                                    mp.setOnCompletionListener {
                                        onPlaybackCompleted()
                                    }
                                    mp.prepare()
                                    mp.seekTo(currentTimestampMs.toInt())
                                    mp.start()
                                    mediaPlayer = mp
                                    surfaceReady = true
                                }
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                surfaceReady = false
                                runCatching {
                                    mediaPlayer?.stop()
                                    mediaPlayer?.release()
                                }
                                mediaPlayer = null
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else if (previewBitmap != null && !previewBitmap.isRecycled) {
            val img = remember(previewBitmap) { previewBitmap.asImageBitmap() }
            Image(
                bitmap = img,
                contentDescription = "Reference frame preview at ${FormatUtils.formatTimestampMs(currentTimestampMs)}",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isDecodingFrame && !isPlaying) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }

        Surface(
            color = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
        ) {
            Text(
                text = FormatUtils.formatTimestampMs(currentTimestampMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}
