package com.droiddeck.launcher.ui

import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build

internal data class WallpaperLoopTrim(val startMs: Long, val endMs: Long)

private const val EDGE_SAMPLE_MS = 500L
private const val MAX_EDGE_MS = 8_000L
private const val MIN_BLACK_EDGE_MS = 1_000L
private const val MIN_LOOP_MS = 2_000L
private const val BLACK_CHANNEL_LIMIT = 18
private const val BLACK_FRAME_PERCENT = 96

internal fun findWallpaperLoopTrim(context: Context, uri: Uri): WallpaperLoopTrim? {
    val video = MediaMetadataRetriever()
    try {
        video.setDataSource(context, uri)
        val duration = video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?: return null
        if (duration < MIN_LOOP_MS || duration > Long.MAX_VALUE / 1_000L) return null
        val frameCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()?.takeIf { it > 0 }
        } else null
        val isBlack: (Long) -> Boolean? = { time ->
            val frameIndex = frameCount?.let { (time.toDouble() / duration * it).toInt().coerceIn(0, it - 1) }
            video.isEdgeBlack(time, frameIndex)
        }
        val scanMs = minOf(MAX_EDGE_MS, duration / 2)
        val start = findVisibleBoundary(0L, EDGE_SAMPLE_MS, scanMs, isBlack) ?: 0L
        val end = findVisibleBoundary(duration - 1L, -EDGE_SAMPLE_MS, scanMs, isBlack) ?: duration
        return if (end - start < MIN_LOOP_MS || (start == 0L && end == duration)) null else WallpaperLoopTrim(start, end)
    } finally {
        video.release()
    }
}

private fun findVisibleBoundary(edgeMs: Long, stepMs: Long, limitMs: Long, isEdgeBlack: (Long) -> Boolean?): Long? {
    if (isEdgeBlack(edgeMs) != true) return null
    var offset = EDGE_SAMPLE_MS
    while (offset + EDGE_SAMPLE_MS <= limitMs) {
        val time = edgeMs + if (stepMs > 0) offset else -offset
        when (isEdgeBlack(time)) {
            null -> return null
            true -> offset += EDGE_SAMPLE_MS
            false -> {
                if (offset <= MIN_BLACK_EDGE_MS || isEdgeBlack(time + stepMs) != false) return null
                val halfway = time - stepMs / 2
                return if (isEdgeBlack(halfway) == false) halfway else time
            }
        }
    }
    return null
}

private fun MediaMetadataRetriever.isEdgeBlack(timeMs: Long, frameIndex: Int?): Boolean? {
    val timeUs = timeMs * 1_000L
    val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && frameIndex != null) {
        getFrameAtIndex(frameIndex)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, 96, 54)
    } else getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
    if (frame == null) return null
    return try {
        val columns = minOf(frame.width, 32)
        val rows = minOf(frame.height, 18)
        // A small source watermark can remain visible during an otherwise black frame.
        val visibleLimit = columns * rows * (100 - BLACK_FRAME_PERCENT) / 100
        var visible = 0
        for (row in 0 until rows) for (column in 0 until columns) {
            val pixel = frame.getPixel(column * frame.width / columns, row * frame.height / rows)
            if (maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) > BLACK_CHANNEL_LIMIT) {
                if (++visible > visibleLimit) return false
            }
        }
        true
    } finally {
        frame.recycle()
    }
}
