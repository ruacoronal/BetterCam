@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.bettercam.app.ui.gallery

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import android.util.Log
import android.view.TextureView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.bettercam.app.R
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.Ruler
import com.bettercam.app.ui.kit.Txt
import kotlin.math.abs
import kotlinx.coroutines.delay

@Stable
class PlayerState(context: Context) {
    private var software = false

    /** Some phones ship hardware decoders that fail on perfectly good files. */
    private val decoders = MediaCodecSelector { mime, secure, tunneling ->
        (if (software) MediaCodecSelector.PREFER_SOFTWARE else MediaCodecSelector.DEFAULT).getDecoderInfos(mime, secure, tunneling)
    }
    val player: ExoPlayer = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true).setMediaCodecSelector(decoders)).build()
    var failed by mutableStateOf(false)
        private set

    var ratio by mutableFloatStateOf(0f)
    var playing by mutableStateOf(false)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)

    /** Tries once more in software before giving up. */
    fun recover(error: PlaybackException) {
        Log.w("PlayerState", "Playback failed, software=$software", error)
        if (software) { failed = true; return }
        software = true
        player.prepare()
    }
}

@Composable
fun rememberPlayer(uri: Uri): PlayerState {
    val context = LocalContext.current
    val state = remember(uri) { PlayerState(context) }
    DisposableEffect(state) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                val ratio = if (size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
                if (ratio > 0f && abs(ratio - state.ratio) > 0.01f) state.ratio = ratio
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { state.playing = isPlaying }
            override fun onPlayerError(error: PlaybackException) = state.recover(error)
            override fun onPlaybackStateChanged(playback: Int) { state.duration = state.player.duration.coerceAtLeast(0) }
        }
        state.player.addListener(listener)
        state.player.setMediaItem(MediaItem.fromUri(uri))
        onDispose { state.player.release() }
    }
    LifecycleResumeEffect(state) { onPauseOrDispose { state.player.pause() } }
    LaunchedEffect(state, state.playing) {
        while (true) {
            state.position = state.player.currentPosition
            if (!state.playing) break
            delay(60)
        }
    }
    return state
}

@Composable
fun VideoSurface(state: PlayerState, modifier: Modifier = Modifier) {
    if (state.failed) return Txt(stringResource(R.string.msg_open_failed_video), modifier.padding(32.dp), color = Ink.Muted, align = TextAlign.Center)
    AndroidView({ TextureView(it).also(state.player::setVideoTextureView) }, modifier.then(if (state.ratio > 0f) Modifier.aspectRatio(state.ratio) else Modifier))
}

@Composable
fun VideoPage(uri: Uri, active: Boolean, chrome: Boolean, onTap: () -> Unit) {
    if (!active) {
        Box(Modifier.fillMaxSize())
        return
    }
    val state = rememberPlayer(uri)
    LaunchedEffect(state) { state.player.prepare(); state.player.playWhenReady = true }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onTap() } }, contentAlignment = Alignment.Center) {
        VideoSurface(state)
        if (chrome) Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 104.dp, start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(if (state.playing) Icons.Pause else Icons.Play, stringResource(if (state.playing) R.string.pause else R.string.play), {
                if (state.playing) state.player.pause() else {
                    if (state.player.playbackState == Player.STATE_ENDED) state.player.seekTo(0)
                    state.player.play()
                }
            }, filled = true)
            Txt(DateUtils.formatElapsedTime(state.position / 1000), Modifier.width(56.dp).padding(start = 10.dp), size = 13.sp, tabular = true)
            val steps = (state.duration / 100).toInt().coerceAtLeast(1) + 1
            Ruler((state.position / 100).toInt().coerceIn(0, steps - 1), steps, { state.player.pause(); state.player.seekTo(it * 100L); state.position = it * 100L }, stringResource(R.string.position), DateUtils.formatElapsedTime(state.position / 1000), Modifier.weight(1f), major = 10, spacing = 5.dp)
        }
    }
}
