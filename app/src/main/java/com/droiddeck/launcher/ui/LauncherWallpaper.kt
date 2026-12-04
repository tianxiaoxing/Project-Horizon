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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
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

internal val LocalLauncherWallpaper = staticCompositionLocalOf<LauncherWallpaperState?> { null }

internal enum class LauncherWallpaperKind { IMAGE, VIDEO }

internal data class LauncherWallpaper(val uri: Uri, val kind: LauncherWallpaperKind, val ownsGrant: Boolean)

internal class LauncherWallpaperState(context: Context) {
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

    private fun readSelection(): LauncherWallpaper? {
        val uri = prefs.getString("uri", null)?.let(Uri::parse) ?: return null
        val kind = LauncherWallpaperKind.entries.firstOrNull { it.name == prefs.getString("kind", null) } ?: return null
        return LauncherWallpaper(uri, kind, prefs.getBoolean("owns-grant", false))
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
            .putBoolean("owns-grant", ownsGrant).commit()
        if (!saved) {
            if (!granted) release(LauncherWallpaper(uri, kind, true))
            problem = R.string.horizon_wallpaper_save_error
            return
        }
        selected = LauncherWallpaper(uri, kind, ownsGrant)
        problem = null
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
    }
}

@Composable
internal fun LauncherWallpaperLayer(wallpaper: LauncherWallpaperState, hidden: Boolean) {
    val selected = wallpaper.selected ?: return
    if (hidden || wallpaper.playbackFailed) return
    when (selected.kind) {
        LauncherWallpaperKind.IMAGE -> AsyncImage(
            model = selected.uri, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(0.42f), onError = { wallpaper.failed(selected) },
        )
        LauncherWallpaperKind.VIDEO -> {
            if (!LocalWindowInfo.current.isWindowFocused) return
            val owner = LocalLifecycleOwner.current
            key(selected, owner) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { VideoWallpaperView(it, owner, selected.uri, wallpaper.playSound) { wallpaper.failed(selected) } },
                    update = { it.setAudioEnabled(wallpaper.playSound) },
                )
            }
        }
    }
}

private class VideoWallpaperView(
    context: Context, private val owner: LifecycleOwner, private val uri: Uri,
    private var audioEnabled: Boolean, private val failed: () -> Unit,
) : TextureView(context), DefaultLifecycleObserver {
    private var player: ExoPlayer? = null
    private var videoSize = VideoSize.UNKNOWN

    init {
        isOpaque = false
        alpha = 0.42f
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
        playback.setMediaItem(MediaItem.fromUri(uri))
        playback.repeatMode = Player.REPEAT_MODE_ONE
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
