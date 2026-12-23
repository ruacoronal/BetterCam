package com.bettercam.app.ui.camera

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bettercam.app.R
import com.bettercam.app.app
import com.bettercam.app.camera.CameraViewModel
import com.bettercam.app.data.CameraMode
import com.bettercam.app.ui.gallery.rememberThumbnail
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.Txt
import com.bettercam.imaging.PhotoFrame
import kotlin.math.abs

@Composable
fun modeName(mode: CameraMode) = stringResource(
    when (mode) {
        CameraMode.TIMELAPSE -> R.string.mode_timelapse
        CameraMode.VIDEO -> R.string.mode_video
        CameraMode.PHOTO -> R.string.mode_photo
        CameraMode.PORTRAIT -> R.string.mode_portrait
        CameraMode.NIGHT -> R.string.mode_night
        CameraMode.PRO -> R.string.mode_pro
    },
)

/** Mode names on a rail; the active one always rests in the centre. */
@Composable
fun ModeCarousel(vm: CameraViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    val centres = remember { mutableStateMapOf<CameraMode, Float>() }
    val widths = remember { mutableStateMapOf<CameraMode, Float>() }
    var width by remember { mutableFloatStateOf(0f) }
    var row by remember { mutableFloatStateOf(0f) }
    // The rail is laid out centred, so its own middle sits at zero shift.
    val shift by animateFloatAsState(row / 2 - (centres[settings.mode] ?: (row / 2)), spring(dampingRatio = 0.85f, stiffness = 380f), label = "rail")
    val now by rememberUpdatedState(settings.mode)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        Modifier.fillMaxWidth().height(44.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.16f to Color.Black, 0.84f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }.clipToBounds().onSizeChanged { width = it.width.toFloat() }.pointerInput(rtl) {
            var total = 0f
            detectHorizontalDragGestures(onDragStart = { total = 0f }) { change, dx ->
                change.consume()
                total += if (rtl) -dx else dx
                if (abs(total) > 56.dp.toPx()) {
                    CameraMode.entries.getOrNull(now.ordinal + if (total < 0) 1 else -1)?.let { haptics?.tick(); vm.setMode(it) }
                    total = 0f
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        // The capsule stays in the middle and breathes to fit the word that glides into it.
        val capsule by animateFloatAsState(widths[settings.mode] ?: 0f, spring(0.75f, 420f), label = "capsule")
        Box(Modifier.size(with(LocalDensity.current) { capsule.toDp() }, 32.dp).clip(CircleShape).background(Color(0x29FFFFFF)))
        Row(Modifier.wrapContentWidth(unbounded = true).onSizeChanged { row = it.width.toFloat() }.graphicsLayer { translationX = shift }) {
            for (mode in CameraMode.entries) {
                val on = mode == settings.mode
                Box(
                    Modifier.height(44.dp).onGloballyPositioned { centres[mode] = it.positionInParent().x + it.size.width / 2f; widths[mode] = it.size.width.toFloat() }
                        .selectable(on, null, null, role = Role.Tab) { haptics?.tick(); vm.setMode(mode) }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { Txt(modeName(mode), size = 14.sp, color = animateColorAsState(if (on) Ink.Accent else Ink.Text, tween(220), label = "mode").value, weight = if (on) FontWeight.SemiBold else FontWeight.Medium, lines = 1) }
            }
        }
    }
}

@Composable
fun ModeList(vm: CameraViewModel, modifier: Modifier) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    Column(modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        for (mode in CameraMode.entries) {
            val on = mode == settings.mode
            Box(Modifier.height(40.dp).selectable(on, null, null, role = Role.Tab) { vm.setMode(mode) }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Txt(modeName(mode), size = 14.sp, color = if (on) Ink.Accent else Ink.Text, weight = if (on) FontWeight.SemiBold else FontWeight.Medium, lines = 1)
            }
        }
    }
}

@Composable
fun ShutterRow(vm: CameraViewModel, turn: Float, vertical: Boolean, looksOpen: Boolean, onLooks: () -> Unit, onGallery: () -> Unit, onEdit: () -> Unit) {
    val recording by vm.engine.recordingState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val left: @Composable () -> Unit = { GalleryButton(vm, turn, onGallery, onEdit) }
    val looks: @Composable () -> Unit = {
        if (recording != null) {
            val paused = recording?.paused == true
            IconButton(if (paused) Icons.Play else Icons.Pause, stringResource(if (paused) R.string.resume else R.string.pause), {
                if (paused) vm.engine.resumeRecording() else vm.engine.pauseRecording()
            }, filled = true, rotation = turn)
        } else IconButton(Icons.Looks, stringResource(R.string.looks), onLooks, active = looksOpen || settings.lookId != "original" || (settings.frame != PhotoFrame.NONE && !settings.mode.isVideo), filled = true, rotation = turn)
    }
    val flip: @Composable () -> Unit = {
        val spin by animateFloatAsState(if (settings.front) 180f else 0f, spring(0.7f, 180f), label = "flip")
        IconButton(Icons.Flip, stringResource(R.string.flip_camera), vm::flipCamera, enabled = recording == null, filled = true, rotation = turn + spin, size = 52.dp)
    }
    if (vertical) Column(Modifier.padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { looks(); flip() }
        ShutterButton(vm)
        left()
    } else Box(Modifier.fillMaxWidth().height(124.dp).padding(bottom = 12.dp)) {
        Box(Modifier.align(Alignment.CenterStart).padding(start = 24.dp)) { left() }
        ShutterButtonBox(vm, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.CenterEnd).padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { looks(); flip() }
    }
}

@Composable
private fun ShutterButtonBox(vm: CameraViewModel, modifier: Modifier) = Box(modifier) { ShutterButton(vm) }

@Composable
private fun ShutterButton(vm: CameraViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val recording by vm.engine.recordingState.collectAsStateWithLifecycle()
    val countdown by vm.countdown.collectAsStateWithLifecycle()
    val burst by vm.burst.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    var held by remember { mutableStateOf(false) }
    val video = settings.mode.isVideo
    val series by vm.series.collectAsStateWithLifecycle()
    val merge by vm.merge.collectAsStateWithLifecycle()
    val active = recording != null || countdown != null || series
    val ring by animateFloatAsState(if (held) 1.07f else 1f, spring(0.5f, 500f), label = "ring")
    val fill by animateColorAsState(if (video || active) Ink.Record else Color.White, tween(240), label = "fill")
    val dim by animateFloatAsState(if (merge != null) 0.35f else 1f, tween(200), label = "dim")
    val inner by animateDpAsState(if (active) 32.dp else if (held) 58.dp else 66.dp, spring(0.7f, 600f), label = "inner")
    val corner by animateDpAsState(if (active) 8.dp else 33.dp, spring(0.9f, 500f), label = "corner")
    val label = stringResource(if (recording != null) R.string.stop_recording else if (series) R.string.stop_series else if (video) R.string.start_recording else R.string.take_photo)
    Box(
        Modifier.size(80.dp).pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    held = true
                    tryAwaitRelease()
                    held = false
                    vm.endBurst()
                },
                onLongPress = { haptics?.firm(); vm.startBurst() },
                onTap = { haptics?.tap(); vm.shutter() },
            )
        }.semantics { contentDescription = label; role = Role.Button; onClick { vm.shutter(); true } },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().scale(ring).border(4.dp, Color.White, CircleShape))
        if (recording != null) Pulse(recording?.paused == true)
        Box(Modifier.size(inner).clip(RoundedCornerShape(corner)).background(fill.copy(alpha = dim)), contentAlignment = Alignment.Center) {
            if (burst > 0) Txt("$burst", size = 20.sp, color = Ink.Black, weight = FontWeight.SemiBold, tabular = true)
        }
    }
}

/** A slow glow that says "still running" without a glance at the clock. */
@Composable
private fun Pulse(paused: Boolean) {
    val beat = androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse")
    val a by beat.animateFloat(0.9f, 0.25f, androidx.compose.animation.core.infiniteRepeatable(tween(1100), androidx.compose.animation.core.RepeatMode.Reverse), label = "beat")
    Box(Modifier.fillMaxSize().border(4.dp, Ink.Record.copy(alpha = if (paused) 0.3f else a), CircleShape))
}

/** The latest shot, with a ring while pictures are still being developed. */
@Composable
private fun GalleryButton(vm: CameraViewModel, turn: Float, onClick: () -> Unit, onEdit: () -> Unit) {
    val haptics = LocalHaptics.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val library by context.app.library.collectAsStateWithLifecycle()
    val pending by context.app.pipeline.pending.collectAsStateWithLifecycle()
    val image = rememberThumbnail(library.firstOrNull(), 192)
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    val newest = library.firstOrNull()?.id
    LaunchedEffect(newest) { if (newest != null) { pop.snapTo(0.7f); pop.animateTo(1f, spring(0.45f, 420f)) } }
    val label = stringResource(R.string.open_gallery)
    Box(
        Modifier.size(56.dp).rotate(turn).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(RoundedCornerShape(14.dp)).background(Ink.Raised)
            .combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.edit), onLongClick = { haptics?.firm(); onEdit() }) { haptics?.tap(); onClick() }.semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else com.bettercam.app.ui.kit.Glyph(Icons.Gallery, tint = Ink.Muted)
        if (pending > 0) {
            val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "busy")
            val a by spin.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "angle")
            Canvas(Modifier.fillMaxSize().background(Color(0x66000000)).padding(15.dp)) {
                drawArc(Color.White, a, 270f, false, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
