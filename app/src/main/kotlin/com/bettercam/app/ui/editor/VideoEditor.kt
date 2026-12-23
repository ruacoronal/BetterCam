@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)

package com.bettercam.app.ui.editor

import android.app.Application
import android.net.Uri
import android.text.format.DateUtils
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SpeedParameters
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.Clock
import androidx.media3.effect.SingleColorLut
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.bettercam.app.R
import com.bettercam.app.app
import com.bettercam.app.photo.toBitmap
import com.bettercam.app.photo.toRaster
import com.bettercam.app.ui.camera.LookStrip
import com.bettercam.app.ui.gallery.ConfirmDialog
import com.bettercam.app.ui.gallery.VideoSurface
import com.bettercam.app.ui.gallery.rememberPlayer
import com.bettercam.app.ui.kit.Choices
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.PillButton
import com.bettercam.app.ui.kit.Txt
import com.bettercam.imaging.ColorRecipe
import com.bettercam.imaging.GeometryOps
import com.bettercam.imaging.Looks
import com.bettercam.imaging.Lut3D
import com.bettercam.imaging.bakeColor
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Media3 wants [red][green][blue] ARGB nodes. */
internal fun Lut3D.toMedia3(): SingleColorLut {
    val full = if (size < 17) Lut3D.bake(17) { sample(it) } else this
    val n = full.size
    val bytes = full.toRgba8()
    return SingleColorLut.createFromCube(Array(n) { r -> Array(n) { g -> IntArray(n) { b ->
        val i = (r + (g + b * n) * n) * 4
        (0xFF shl 24) or (bytes[i].toInt() and 0xFF shl 16) or (bytes[i + 1].toInt() and 0xFF shl 8) or (bytes[i + 2].toInt() and 0xFF)
    } } })
}

class VideoEditorModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app
    var progress by mutableStateOf<Float?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    suspend fun effects(lookId: String): List<Effect> {
        val look = app.looks.byId(lookId)
        if (look == null || look.id == "original") return emptyList()
        return withContext(Dispatchers.Default) { listOf(bakeColor(ColorRecipe.NEUTRAL, look, 1f, app.looks.cube(look)).toMedia3()) }
    }

    fun export(uri: Uri, fromMs: Long, toMs: Long, lookId: String, mute: Boolean, speed: Float, onDone: (Uri) -> Unit) {
        if (progress != null) return
        progress = 0f
        failed = false
        viewModelScope.launch {
            val file = File.createTempFile("export", ".mp4", app.cacheDir)
            try {
                val clip = MediaItem.Builder().setUri(uri).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(fromMs).setEndPositionMs(toMs).build()).build()
                val item = EditedMediaItem.Builder(clip).setRemoveAudio(mute).setEffects(Effects(emptyList(), effects(lookId)))
                if (speed != 1f) item.setSpeed(SpeedParameters(object : SpeedProvider {
                    override fun getSpeed(timeUs: Long) = speed
                    override fun getNextSpeedChangeTimeUs(timeUs: Long) = androidx.media3.common.C.TIME_UNSET
                }, true))
                val ok = transform(item.build(), file, MediaCodecSelector.DEFAULT) || transform(item.build(), file, MediaCodecSelector.PREFER_SOFTWARE)
                failed = !ok
                if (ok) onDone(app.media.importVideo(file, app.media.fileName("EDIT", "mp4")))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("VideoEditor", "Export failed", e)
                failed = true
            } finally {
                file.delete()
                progress = null
            }
        }
    }

    private suspend fun transform(item: EditedMediaItem, file: File, decoders: MediaCodecSelector): Boolean = coroutineScope {
        val t = Transformer.Builder(app)
            .setAssetLoaderFactory(DefaultAssetLoaderFactory(app, DefaultDecoderFactory.Builder(app).setMediaCodecSelector(decoders).setEnableDecoderFallback(true).build(), Clock.DEFAULT, null))
            .build()
        val ticker = launch {
            val holder = ProgressHolder()
            while (true) {
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress = holder.progress / 100f
                delay(150)
            }
        }
        try {
            suspendCancellableCoroutine { next ->
                t.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (next.isActive) next.resume(true) }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        Log.w("VideoEditor", "Export failed", exportException)
                        if (next.isActive) next.resume(false)
                    }
                })
                t.start(item, file.path)
            }
        } finally {
            ticker.cancel()
            // Runs on success too, where it does nothing.
            t.cancel()
        }
    }
}

@Composable
fun VideoEditorScreen(uri: Uri, onClose: (saved: Uri?) -> Unit) {
    val context = LocalContext.current
    val model: VideoEditorModel = viewModel(key = uri.toString())
    val state = rememberPlayer(uri)
    var look by rememberSaveable { mutableStateOf("original") }
    var mute by rememberSaveable { mutableStateOf(false) }
    var speed by rememberSaveable { mutableFloatStateOf(1f) }
    var from by rememberSaveable { mutableLongStateOf(0L) }
    var to by rememberSaveable { mutableLongStateOf(0L) }
    val custom by context.app.looks.customLooks.collectAsStateWithLifecycle()
    val busy = model.progress != null
    val changed = look != "original" || mute || speed != 1f || from > 0 || to in 1 until state.duration
    var leaving by remember { mutableStateOf(false) }
    val close = { if (changed) leaving = true else onClose(null) }
    BackHandler { if (!busy) close() }

    LaunchedEffect(state, look) {
        state.player.setVideoEffects(model.effects(look))
        if (state.player.playbackState == Player.STATE_IDLE) state.player.prepare()
        else if (!state.player.isPlaying) {
            // A paused picture is only drawn again after a seek, and a seek to the same millisecond is ignored.
            val at = state.player.currentPosition
            state.player.seekTo(if (at > 0) at - 1 else 1)
        }
    }
    LaunchedEffect(mute) { state.player.volume = if (mute) 0f else 1f }
    LaunchedEffect(speed) { state.player.setPlaybackSpeed(speed) }
    LaunchedEffect(state.duration) { if (to == 0L && state.duration > 0) to = state.duration }
    // Loop inside the trimmed range.
    LaunchedEffect(state.position, from, to) { if (state.playing && to > 0 && state.position >= to - 20) state.player.seekTo(from) }

    val clip by produceState<Clip?>(null, uri) { value = withContext(Dispatchers.IO) { filmstrip(context, uri) } }
    val frames = clip?.frames.orEmpty()
    // The surface gets its final size first: the effects pipeline does not clear what a resize leaves behind.
    LaunchedEffect(clip) { clip?.let { state.ratio = it.ratio } }
    val thumbs by produceState(emptyMap<String, ImageBitmap>(), frames.size, custom) {
        val base = frames.firstOrNull() ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val raster = androidx.core.graphics.createBitmap(base.width, base.height).also { android.graphics.Canvas(it).drawBitmap(base.asAndroidBitmap(), 0f, 0f, null) }.toRaster()
            val side = minOf(raster.width, raster.height)
            val tile = GeometryOps.crop(raster, (raster.width - side) / 2, (raster.height - side) / 2, side, side)
            (Looks.all + custom).associate { l -> l.id to tile.copy().also { bakeColor(ColorRecipe.NEUTRAL, l, 1f, context.app.looks.cube(l)).apply(it) }.toBitmap().asImageBitmap() }
        }
    }

    Column(Modifier.fillMaxSize().background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Close, stringResource(R.string.cancel), close, enabled = !busy)
            Box(Modifier.weight(1f))
            PillButton(model.progress?.let { "${(it * 100).toInt()}%" } ?: stringResource(R.string.save), {
                state.player.pause()
                model.export(uri, from, to, look, mute, speed, onClose)
            }, Modifier.padding(end = 6.dp), primary = true, enabled = changed && !busy && to > from)
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
            if (state.ratio > 0f) VideoSurface(state)
            if (model.failed) Txt(stringResource(R.string.msg_save_failed), Modifier.align(Alignment.TopCenter).background(Ink.Raised).padding(10.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(if (state.playing) Icons.Pause else Icons.Play, stringResource(if (state.playing) R.string.pause else R.string.play), {
                if (state.playing) state.player.pause() else {
                    if (state.player.currentPosition !in from until (to - 40).coerceAtLeast(from + 1) || state.player.playbackState == Player.STATE_ENDED) state.player.seekTo(from)
                    state.player.play()
                }
            }, enabled = !busy)
            TrimBar(frames, state.duration, from, to, state.position, { a, b, at -> from = a; to = b; state.player.pause(); state.player.seekTo(at) }, Modifier.weight(1f))
        }
        Txt("${DateUtils.formatElapsedTime(from / 1000)} – ${DateUtils.formatElapsedTime(to / 1000)}", Modifier.fillMaxWidth().padding(top = 6.dp), size = 13.sp, color = Ink.Muted, align = androidx.compose.ui.text.style.TextAlign.Center, tabular = true)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(if (mute) Icons.Mute else Icons.Sound, stringResource(R.string.mute), { mute = !mute }, active = mute, enabled = !busy)
            Choices(listOf(0.5f, 1f, 1.5f, 2f, 4f), speed, { "${if (it % 1f == 0f) it.toInt() else it}×" }, { speed = it }, enabled = { !busy })
        }
        LookStrip(remember(custom) { Looks.all + custom }, look, thumbs, { if (!busy) look = it.id }, Modifier.padding(bottom = 12.dp))
    }
    if (leaving) ConfirmDialog(stringResource(R.string.discard_title), stringResource(R.string.discard_body), stringResource(R.string.discard), { onClose(null) }) { leaving = false }
}

private class Clip(val frames: List<ImageBitmap>, val ratio: Float)

private fun filmstrip(context: android.content.Context, uri: Uri): Clip {
    val r = android.media.MediaMetadataRetriever()
    return try {
        r.setDataSource(context, uri)
        val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        fun number(key: Int) = r.extractMetadata(key)?.toFloatOrNull() ?: 0f
        val w = number(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = number(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val turned = number(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180f != 0f
        val frames = (0 until 8).mapNotNull { i ->
            val at = ms * 1000 * i / 8
            val frame = if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(at, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
            else r.getFrameAtTime(at)?.let { android.graphics.Bitmap.createScaledBitmap(it, 160, (160f * it.height / it.width).toInt().coerceAtLeast(1), true) }
            frame?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)?.asImageBitmap()
        }
        Clip(frames, if (w <= 0f || h <= 0f) 1f else if (turned) h / w else w / h)
    } catch (e: RuntimeException) {
        Clip(emptyList(), 1f)
    } finally {
        r.release()
    }
}

@Composable
private fun TrimBar(frames: List<ImageBitmap>, duration: Long, from: Long, to: Long, position: Long, onChange: (Long, Long, Long) -> Unit, modifier: Modifier) {
    val label = stringResource(R.string.trim)
    val a by rememberUpdatedState(from)
    val b by rememberUpdatedState(to)
    val change by rememberUpdatedState(onChange)
    Canvas(modifier.height(52.dp).semantics { contentDescription = label }.pointerInput(duration) {
        if (duration <= 0) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            fun time(x: Float) = (x / size.width * duration).toLong().coerceIn(0, duration)
            val touch = time(down.position.x)
            val left = kotlin.math.abs(touch - a) <= kotlin.math.abs(touch - b)
            // At least half a second must remain.
            val least = minOf(500L, duration)
            fun move(x: Float) { if (left) time(x).coerceAtMost(b - least).coerceAtLeast(0).let { change(it, b, it) } else time(x).coerceAtLeast(a + least).coerceAtMost(duration).let { change(a, it, it) } }
            move(down.position.x)
            drag(down.id) { it.consume(); move(it.position.x) }
        }
    }) {
        val cell = size.width / 8
        frames.forEachIndexed { i, f ->
            val side = minOf(f.width, f.height)
            val sw = (side * (cell / size.height)).toInt().coerceIn(1, f.width)
            drawImage(f, IntOffset((f.width - sw) / 2, (f.height - side) / 2), IntSize(sw, side), IntOffset((i * cell).toInt(), 0), IntSize(cell.toInt() + 1, size.height.toInt()))
        }
        if (duration <= 0) return@Canvas
        val x0 = size.width * from / duration
        val x1 = size.width * to / duration
        drawRect(Color(0xB3000000), size = Size(x0, size.height))
        drawRect(Color(0xB3000000), Offset(x1, 0f), Size(size.width - x1, size.height))
        val w = 3.dp.toPx()
        drawRoundRect(Ink.Accent, Offset(x0 + w / 2, w / 2), Size((x1 - x0 - w).coerceAtLeast(1f), size.height - w), CornerRadius(8.dp.toPx()), style = Stroke(w))
        for (x in listOf(x0, x1 - 10.dp.toPx())) drawRoundRect(Ink.Accent, Offset(x, 0f), Size(10.dp.toPx(), size.height), CornerRadius(4.dp.toPx()))
        val now = size.width * position / duration
        drawLine(Color.White, Offset(now, 0f), Offset(now, size.height), 2.dp.toPx())
    }
}
