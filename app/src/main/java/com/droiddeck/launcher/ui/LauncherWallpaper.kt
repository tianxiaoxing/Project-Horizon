package com.droiddeck.launcher.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalLauncherWallpaper = staticCompositionLocalOf<LauncherWallpaperState?> { null }
internal val LocalLauncherWallpaperVisible = staticCompositionLocalOf { false }

private const val WALLPAPER_OPACITY = 0.52f

internal enum class LauncherWallpaperKind { IMAGE, VIDEO }

internal data class LauncherWallpaper(
    val uri: Uri, val kind: LauncherWallpaperKind, val ownsGrant: Boolean,
    val loopTrim: WallpaperLoopTrim? = null,
)

internal class LauncherWallpaperState(context: Context) {
    private val context = context.applicationContext
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("horizon-wallpaper", Context.MODE_PRIVATE)
    private val readPermission = Intent.FLAG_GRANT_READ_URI_PERMISSION
    var selected by mutableStateOf(readSelection())
        private set
    var playSound by mutableStateOf(prefs.getBoolean("play-sound", false))
        private set
    var problem by mutableStateOf<Int?>(null)
        private set
    var playbackFailed by mutableStateOf(false)
        private set
    var analyzingLoop by mutableStateOf(false)
        private set
    var loopNotice by mutableStateOf<Int?>(null)
        private set

    private fun readSelection(): LauncherWallpaper? {
        val uri = prefs.getString("uri", null)?.let(Uri::parse) ?: return null
        val kind = LauncherWallpaperKind.entries.firstOrNull { it.name == prefs.getString("kind", null) } ?: return null
        val start = prefs.getLong("loop-start-ms", 0L)
        val end = prefs.getLong("loop-end-ms", 0L)
        val loopTrim = if (kind == LauncherWallpaperKind.VIDEO && start >= 0 && end > start) {
            WallpaperLoopTrim(start, end)
        } else null
        return LauncherWallpaper(uri, kind, prefs.getBoolean("owns-grant", false), loopTrim)
    }

    fun select(uri: Uri, kind: LauncherWallpaperKind) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            problem = R.string.horizon_wallpaper_access_error
            return
        }
        val previous = selected
        val granted = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        try {
            if (!granted) resolver.takePersistableUriPermission(uri, readPermission)
        } catch (e: SecurityException) {
            Log.w("HorizonWallpaper", "Could not retain wallpaper access", e)
            problem = R.string.horizon_wallpaper_access_error
            return
        }
        val ownsGrant = !granted || (previous?.uri == uri && previous.ownsGrant)
        val saved = prefs.edit().putString("uri", uri.toString()).putString("kind", kind.name)
            .putBoolean("owns-grant", ownsGrant).remove("loop-start-ms").remove("loop-end-ms").commit()
        if (!saved) {
            if (!granted) release(LauncherWallpaper(uri, kind, true))
            problem = R.string.horizon_wallpaper_save_error
            return
        }
        selected = LauncherWallpaper(uri, kind, ownsGrant)
        problem = null
        loopNotice = null
        playbackFailed = false
        if (previous != null && previous.uri != uri) release(previous)
    }

    fun setAudioEnabled(enabled: Boolean) {
        if (!prefs.edit().putBoolean("play-sound", enabled).commit()) {
            problem = R.string.horizon_wallpaper_save_error
            return
        }
        playSound = enabled
        if (!playbackFailed) problem = null
    }

    suspend fun detectLoopTrim() {
        val video = selected?.takeIf { it.kind == LauncherWallpaperKind.VIDEO } ?: return
        if (analyzingLoop) return
        analyzingLoop = true
        loopNotice = null
        try {
            val trim = withContext(Dispatchers.IO) { findWallpaperLoopTrim(context, video.uri) }
            if (selected != video) return
            if (trim == null) {
                loopNotice = R.string.horizon_wallpaper_no_black_edges
            } else {
                saveLoopTrim(video, trim)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("HorizonWallpaper", "Could not analyze wallpaper loop", error)
            if (selected == video) loopNotice = R.string.horizon_wallpaper_loop_error
        } finally {
            analyzingLoop = false
        }
    }

    fun restoreFullLoop() {
        val video = selected ?: return
        saveLoopTrim(video, null)
    }

    private fun saveLoopTrim(video: LauncherWallpaper, trim: WallpaperLoopTrim?) {
        val edit = prefs.edit()
        if (trim != null) edit.putLong("loop-start-ms", trim.startMs).putLong("loop-end-ms", trim.endMs)
        else edit.remove("loop-start-ms").remove("loop-end-ms")
        if (!edit.commit()) {
            loopNotice = R.string.horizon_wallpaper_save_error
            return
        }
        selected = video.copy(loopTrim = trim)
        loopNotice = null
        playbackFailed = false
        problem = null
    }

    fun reset() {
        if (!prefs.edit().clear().commit()) {
            problem = R.string.horizon_wallpaper_save_error
            return
        }
        val previous = selected
        selected = null
        playSound = false
        playbackFailed = false
        problem = null
        loopNotice = null
        if (previous != null) release(previous)
    }

    fun failed(wallpaper: LauncherWallpaper) {
        if (selected != wallpaper) return
        playbackFailed = true
        problem = R.string.horizon_wallpaper_media_error
    }

    private fun release(wallpaper: LauncherWallpaper) {
        if (!wallpaper.ownsGrant) return
        try {
            resolver.releasePersistableUriPermission(wallpaper.uri, readPermission)
        } catch (e: SecurityException) {
            Log.w("HorizonWallpaper", "Wallpaper access was already revoked", e)
        }
    }
}

@Composable
internal fun rememberLauncherWallpaper(): LauncherWallpaperState {
    val context = LocalContext.current.applicationContext
    return remember(context) { LauncherWallpaperState(context) }
}

@Composable
internal fun LauncherWallpaperRow() {
    val wallpaper = LocalLauncherWallpaper.current ?: return
    val scope = rememberCoroutineScope()
    val image = rememberLauncherForActivityResult(OpenDocument()) {
        if (it != null) wallpaper.select(it, LauncherWallpaperKind.IMAGE)
    }
    val video = rememberLauncherForActivityResult(OpenDocument()) {
        if (it != null) wallpaper.select(it, LauncherWallpaperKind.VIDEO)
    }
    SettingsRow(
        stringResource(R.string.horizon_wallpaper),
        wallpaper.problem?.let { stringResource(it) } ?: stringResource(when (wallpaper.selected?.kind) {
            LauncherWallpaperKind.IMAGE -> R.string.horizon_wallpaper_image_active
            LauncherWallpaperKind.VIDEO -> R.string.horizon_wallpaper_video_active
            null -> R.string.horizon_wallpaper_hint
        }),
        stacked = true,
    ) {
        Actions {
            SecondaryButton(stringResource(R.string.horizon_wallpaper_pick_image), compact = true) { image.launch(arrayOf("image/*")) }
            SecondaryButton(stringResource(R.string.horizon_wallpaper_pick_video), compact = true) { video.launch(arrayOf("video/*")) }
            if (wallpaper.selected != null) {
                SecondaryButton(stringResource(R.string.horizon_wallpaper_default), compact = true, onClick = wallpaper::reset)
            }
        }
    }
    if (wallpaper.selected?.kind == LauncherWallpaperKind.VIDEO) {
        val soundLabel = stringResource(R.string.horizon_wallpaper_play_sound)
        SettingsRow(soundLabel, null) {
            ToggleSwitch(wallpaper.playSound, label = soundLabel, onChange = wallpaper::setAudioEnabled)
        }
        val loopTrimmed = wallpaper.selected?.loopTrim != null
        val loopHint = wallpaper.loopNotice ?: if (loopTrimmed) R.string.horizon_wallpaper_loop_trimmed else null
        SettingsRow(
            stringResource(R.string.horizon_wallpaper_loop),
            loopHint?.let { stringResource(it) },
            stacked = true,
        ) {
            SecondaryButton(
                stringResource(when {
                    wallpaper.analyzingLoop -> R.string.horizon_wallpaper_analyzing_loop
                    loopTrimmed -> R.string.horizon_wallpaper_full_loop
                    else -> R.string.horizon_wallpaper_trim_loop
                }),
                enabled = !wallpaper.analyzingLoop, compact = true,
            ) {
                if (loopTrimmed) wallpaper.restoreFullLoop() else scope.launch { wallpaper.detectLoopTrim() }
            }
        }
    }
}

@Composable
internal fun LauncherWallpaperLayer(wallpaper: LauncherWallpaperState) {
    val selected = wallpaper.selected ?: return
    when (selected.kind) {
        LauncherWallpaperKind.IMAGE -> AsyncImage(
            model = selected.uri, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(WALLPAPER_OPACITY), onError = { wallpaper.failed(selected) },
        )
        LauncherWallpaperKind.VIDEO -> {
            val owner = LocalLifecycleOwner.current
            key(selected, owner) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { VideoWallpaperView(it, owner, selected, wallpaper.playSound) { wallpaper.failed(selected) } },
                    update = { it.setAudioEnabled(wallpaper.playSound) },
                )
            }
        }
    }
}

private class VideoWallpaperView(
    context: Context, private val owner: LifecycleOwner, private val wallpaper: LauncherWallpaper,
    private var audioEnabled: Boolean, private val failed: () -> Unit,
) : TextureView(context), DefaultLifecycleObserver {
    private var player: ExoPlayer? = null
    private var videoSize = VideoSize.UNKNOWN

    init {
        isOpaque = false
        alpha = WALLPAPER_OPACITY
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        owner.lifecycle.addObserver(this)
    }

    override fun onDetachedFromWindow() {
        owner.lifecycle.removeObserver(this)
        releasePlayer()
        super.onDetachedFromWindow()
    }

    override fun onResume(owner: LifecycleOwner) {
        if (player != null) return
        val playback = ExoPlayer.Builder(context).build()
        player = playback
        configureTracks(playback)
        playback.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
                updateCrop()
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (tracks.groups.isNotEmpty() && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) finishWithError()
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w("HorizonWallpaper", "Could not play wallpaper", error)
                finishWithError()
            }
        })
        playback.setVideoTextureView(this)
        val item = MediaItem.Builder().setUri(wallpaper.uri).apply {
            wallpaper.loopTrim?.let { trim ->
                setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(trim.startMs)
                        .setEndPositionMs(trim.endMs)
                        .build(),
                )
            }
        }.build()
        // Queue the next copy so a loop can buffer its opening while this one is playing.
        playback.setMediaItems(listOf(item, item))
        playback.repeatMode = Player.REPEAT_MODE_ALL
        playback.prepare()
        playback.play()
    }

    override fun onPause(owner: LifecycleOwner) = releasePlayer()

    fun setAudioEnabled(enabled: Boolean) {
        if (audioEnabled == enabled) return
        audioEnabled = enabled
        val playback = player ?: return
        configureTracks(playback)
        playback.play()
    }

    private fun configureTracks(playback: ExoPlayer) {
        playback.trackSelectionParameters = playback.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !audioEnabled)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        playback.setAudioAttributes(AudioAttributes.DEFAULT, audioEnabled)
        playback.setHandleAudioBecomingNoisy(audioEnabled)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateCrop()
    }

    private fun updateCrop() {
        val videoWidth = videoSize.width * videoSize.pixelWidthHeightRatio
        if (width <= 0 || height <= 0 || videoWidth <= 0 || videoSize.height <= 0) return
        val scale = maxOf(width / videoWidth, height.toFloat() / videoSize.height)
        setTransform(Matrix().apply {
            setScale(videoWidth * scale / width, videoSize.height * scale / height, width / 2f, height / 2f)
        })
    }

    private fun finishWithError() {
        releasePlayer()
        failed()
    }

    private fun releasePlayer() {
        val playback = player ?: return
        player = null
        playback.release()
    }
}
