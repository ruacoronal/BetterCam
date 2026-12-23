package com.bettercam.app.ui.camera

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bettercam.app.R
import com.bettercam.app.camera.CameraProblem
import com.bettercam.app.camera.CameraViewModel
import com.bettercam.app.camera.ScannedCode
import com.bettercam.app.data.CameraMode
import com.bettercam.app.data.GridStyle
import com.bettercam.app.photo.ShotKind
import com.bettercam.app.ui.kit.Chip
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.Txt
import com.bettercam.imaging.Histogram
import com.bettercam.imaging.PhotoFrame
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private enum class Drag { NONE, PINCH, EXPOSURE, SWIPE, DONE }

@Composable
fun Viewfinder(vm: CameraViewModel, visible: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val curtain by vm.curtain.collectAsStateWithLifecycle()
    val starting by vm.starting.collectAsStateWithLifecycle()
    val problem by vm.engine.error.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    var preview by remember { mutableStateOf<PreviewView?>(null) }
    var reticle by remember { mutableStateOf<Offset?>(null) }
    var touched by remember { mutableIntStateOf(0) }
    val locked by vm.locked.collectAsStateWithLifecycle()
    val ev by vm.ev.collectAsStateWithLifecycle()
    val caps by vm.engine.caps.collectAsStateWithLifecycle()
    val evNow by rememberUpdatedState(ev)
    val modeNow by rememberUpdatedState(settings.mode)
    val capsNow by rememberUpdatedState(caps)

    LaunchedEffect(touched, locked) {
        if (reticle != null && !locked) {
            delay(if (evNow != 0f) 6000 else 3000)
            reticle = null
        }
    }
    LaunchedEffect(settings.front, settings.mode) { reticle = null }

    BoxWithConstraints(modifier.clipToBounds().background(Ink.Black)) {
        // With a frame, the live picture moves into the window of its paper.
        val frame = if (settings.mode.isVideo) PhotoFrame.NONE else settings.frame
        val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val place = frame.place(area, area.width / area.height)
        val picture = if (frame == PhotoFrame.NONE) Rect(Offset.Zero, area) else Rect(place.picture.center - Offset(place.picture.width / 2, place.picture.width * area.height / area.width / 2), Size(place.picture.width, place.picture.width * area.height / area.width))
        val shift by rememberUpdatedState(picture.topLeft)
        val live = with(LocalDensity.current) { Modifier.offset { IntOffset(picture.left.roundToInt(), picture.top.roundToInt()) }.requiredSize(picture.width.toDp(), picture.height.toDp()).align(AbsoluteAlignment.TopLeft) }
        AndroidView(
            factory = {
                PreviewView(it).apply {
                    implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    (context as? Activity)?.window?.let(::setScreenFlashWindow)
                    vm.engine.attach(surfaceProvider)
                    vm.setScreenFlash(screenFlash)
                    preview = this
                }
            },
            modifier = live,
            onRelease = { if (vm.engine.detach(it.surfaceProvider)) vm.setScreenFlash(null) },
        )
        val description = stringResource(R.string.viewfinder)
        Box(
            Modifier.fillMaxSize().testTag("viewfinder").semantics { contentDescription = description }.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val start = down.position
                    var drag = Drag.NONE
                    var from = 0f
                    val deadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                    var now = down.uptimeMillis
                    fun focus(hold: Boolean) {
                        val view = preview ?: return
                        reticle = start
                        touched++
                        vm.focus(view.meteringPointFactory.createPoint(start.x - shift.x, start.y - shift.y), hold) { if (hold) haptics?.firm() }
                    }
                    while (true) {
                        val event = if (drag == Drag.NONE) withTimeoutOrNull((deadline - now).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
                        if (event == null) {
                            focus(hold = true)
                            drag = Drag.DONE
                            continue
                        }
                        now = event.changes.first().uptimeMillis
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            if (drag == Drag.NONE) focus(hold = false)
                            break
                        }
                        val moved = pressed.first().position - start
                        when {
                            drag == Drag.PINCH || (pressed.size >= 2 && drag == Drag.NONE) -> {
                                drag = Drag.PINCH
                                val z = event.calculateZoom()
                                if (z != 1f) vm.setZoom(vm.engine.zoom.value * z)
                                event.changes.forEach { it.consume() }
                            }
                            drag == Drag.NONE && hypot(moved.x, moved.y) > viewConfiguration.touchSlop * 1.5f -> {
                                drag = if (abs(moved.y) >= abs(moved.x)) Drag.EXPOSURE else Drag.SWIPE
                                from = evNow
                            }
                            drag == Drag.EXPOSURE -> {
                                val c = capsNow
                                val limit = minOf(3f, c.evRange.last * c.evStep)
                                if (limit > 0f) {
                                    val next = ((from - moved.y / size.height * 6f) * 10f).roundToInt() / 10f
                                    vm.setEv(next.coerceIn(-limit, limit))
                                    touched++
                                }
                            }
                            drag == Drag.SWIPE && abs(moved.x) > size.width * 0.16f -> {
                                val next = CameraMode.entries.getOrNull(modeNow.ordinal + if (moved.x < 0) 1 else -1)
                                if (next != null) { haptics?.tap(); vm.setMode(next) }
                                drag = Drag.DONE
                            }
                        }
                    }
                }
            },
        )

        Grid(settings.grid)
        val pro = settings.mode == CameraMode.PRO || settings.mode.isVideo
        if (settings.level) LevelLine(vm)
        reticle?.let { Reticle(it, ev, locked, touched) }

        // Blink
        val shade = remember { Animatable(0f) }
        LaunchedEffect(vm) { vm.blink.collect { shade.snapTo(0.85f); shade.animateTo(0f, tween(180)) } }
        if (shade.value > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = shade.value)))

        // The previous frame, blown up from 160 pixels, hides the camera restart.
        val cover by animateFloatAsState(if (starting && problem == null) 1f else 0f, tween(if (starting) 80 else 260), label = "cover")
        if (cover > 0f) {
            Box(Modifier.fillMaxSize().alpha(cover).background(Ink.Black)) {
                curtain?.let { Image(it, null, Modifier.fillMaxSize().scale(1.08f).blur(28.dp).alpha(0.75f), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High) }
            }
        }

        if (frame != PhotoFrame.NONE) Canvas(Modifier.fillMaxSize()) {
            drawPath(Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addRect(place.card) }, Color.Black)
            drawPaper(frame, place)
        } else Canvas(Modifier.fillMaxSize()) {
            // The camera image lies below the window and cannot be clipped, so its corners are painted over.
            val r = CornerRadius(16.dp.toPx())
            drawPath(Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addRoundRect(RoundRect(Rect(Offset.Zero, size), r)) }, Color.Black)
        }
        if (settings.histogram && pro) {
            val h by vm.histogram.collectAsStateWithLifecycle()
            h?.let { HistogramView(it, Modifier.align(Alignment.TopStart).padding(12.dp)) }
        }
        RecordingTimer(vm, Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        Countdown(vm, Modifier.align(Alignment.Center))
        MergeRing(vm, Modifier.align(Alignment.Center))
        problem?.let { ProblemCard(it, Modifier.align(Alignment.Center)) }
    }
}

@Composable
private fun Grid(style: GridStyle) {
    if (style == GridStyle.OFF) return
    Canvas(Modifier.fillMaxSize()) {
        val c = Color.White.copy(alpha = 0.38f)
        val w = 1.dp.toPx()
        fun split(vararg at: Float) = at.forEach {
            drawLine(c, Offset(size.width * it, 0f), Offset(size.width * it, size.height), w)
            drawLine(c, Offset(0f, size.height * it), Offset(size.width, size.height * it), w)
        }
        when (style) {
            GridStyle.THIRDS -> split(1 / 3f, 2 / 3f)
            GridStyle.GOLDEN -> split(0.382f, 0.618f)
            GridStyle.SQUARE -> {
                val s = minOf(size.width, size.height)
                drawRect(c, Offset((size.width - s) / 2, (size.height - s) / 2), Size(s, s), style = Stroke(w))
                split(0.5f)
            }
            GridStyle.DIAGONAL -> {
                val s = minOf(size.width, size.height)
                drawLine(c, Offset.Zero, Offset(s, s), w)
                drawLine(c, Offset(size.width, 0f), Offset(size.width - s, s), w)
                drawLine(c, Offset(0f, size.height), Offset(s, size.height - s), w)
                drawLine(c, Offset(size.width, size.height), Offset(size.width - s, size.height - s), w)
            }
            GridStyle.OFF -> Unit
        }
    }
}

/** Appears only when the picture is nearly straight, and turns solid when it is. */
@Composable
private fun LevelLine(vm: CameraViewModel) {
    val a by vm.motion.attitude.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    val straight = !a.flat && abs(a.roll) < 0.6f
    var was by remember { mutableStateOf(true) }
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(straight) {
        if (straight && !was) haptics?.tick()
        was = straight
        // Once level, the line has done its job and leaves the picture alone.
        shown = true
        if (straight) { delay(1200); shown = false }
    }
    val fade by animateFloatAsState(if (shown) 1f else 0f, tween(300), label = "level")
    Canvas(Modifier.fillMaxSize()) {
        val centre = Offset(size.width / 2, size.height / 2)
        if (a.flat) {
            // Looking straight down or up: two crosses to bring together.
            val away = Offset(-a.tiltX, a.tiltY) * (size.width * 0.9f)
            if (hypot(a.tiltX, a.tiltY) < 0.3f) {
                val on = hypot(a.tiltX, a.tiltY) < 0.012f
                cross(centre, if (on) Ink.Accent else Color.White.copy(alpha = 0.6f))
                if (!on) cross(centre + away, Color.White.copy(alpha = 0.9f))
            }
            return@Canvas
        }
        if (abs(a.roll) > 12f) return@Canvas
        val alpha = ((12f - abs(a.roll)) / 6f).coerceIn(0f, 1f)
        val half = minOf(size.width, size.height) * 0.16f
        val base = Math.toRadians((a.quarter * 90).toDouble())
        val now = Math.toRadians((a.quarter * 90 + a.roll).toDouble())
        fun line(angle: Double, from: Float, to: Float, c: Color) {
            val d = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
            drawLine(c, centre + d * from, centre + d * to, 1.6.dp.toPx(), StrokeCap.Round)
            drawLine(c, centre - d * from, centre - d * to, 1.6.dp.toPx(), StrokeCap.Round)
        }
        if (straight) line(base, 0f, half * 1.35f, Ink.Accent.copy(alpha = 0.9f * fade))
        else {
            line(base, half * 1.1f, half * 1.35f, Color.White.copy(alpha = 0.5f * alpha))
            line(now, 0f, half, Color.White.copy(alpha = 0.9f * alpha))
        }
    }
}

private fun DrawScope.cross(at: Offset, c: Color) {
    val r = 11.dp.toPx()
    drawLine(c, at - Offset(r, 0f), at + Offset(r, 0f), 1.6.dp.toPx())
    drawLine(c, at - Offset(0f, r), at + Offset(0f, r), 1.6.dp.toPx())
}

@Composable
private fun Reticle(at: Offset, ev: Float, locked: Boolean, key: Int) {
    val scale = remember { Animatable(1.35f) }
    LaunchedEffect(at) { scale.snapTo(1.35f); scale.animateTo(1f, tween(220)) }
    val idle = remember { Animatable(1f) }
    LaunchedEffect(key, locked) { idle.snapTo(1f); if (!locked) { delay(1200); idle.animateTo(0.5f, tween(400)) } }
    Canvas(Modifier.fillMaxSize()) {
        val r = 36.dp.toPx() * scale.value
        val c = Ink.Accent.copy(alpha = idle.value)
        val w = 1.5.dp.toPx()
        drawRoundRect(c, at - Offset(r, r), Size(r * 2, r * 2), CornerRadius(10.dp.toPx()), style = Stroke(w))
        // Exposure slider on whichever side has room.
        val side = if (at.x > size.width - 90.dp.toPx()) -1f else 1f
        val x = at.x + side * (r + 18.dp.toPx())
        val span = 62.dp.toPx()
        val y = at.y - ev / 3f * span
        val gap = 13.dp.toPx()
        if (ev != 0f) {
            if (y - gap > at.y - span) drawLine(c, Offset(x, at.y - span), Offset(x, y - gap), w)
            if (y + gap < at.y + span) drawLine(c, Offset(x, y + gap), Offset(x, at.y + span), w)
        }
        drawCircle(c, 4.dp.toPx(), Offset(x, y))
        for (i in 0 until 8) {
            val a = Math.PI / 4 * i
            val d = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
            drawLine(c, Offset(x, y) + d * 6.5.dp.toPx(), Offset(x, y) + d * 9.dp.toPx(), w, StrokeCap.Round)
        }
    }
    if (locked) Box(Modifier.fillMaxSize().padding(top = 14.dp), contentAlignment = Alignment.TopCenter) {
        Chip(stringResource(R.string.ae_af_lock), icon = Icons.Lock, tint = Ink.Accent)
    }
}

@Composable
fun HistogramView(h: Histogram, modifier: Modifier = Modifier) {
    Canvas(modifier.size(112.dp, 62.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000))) {
        val bins = 64
        fun group(v: IntArray) = FloatArray(bins) { b -> (0 until 4).sumOf { v[b * 4 + it] }.toFloat() }
        val r = group(h.red)
        val g = group(h.green)
        val b = group(h.blue)
        // The end bins often hold spikes that would flatten everything else.
        val peak = listOf(r, g, b).maxOf { v -> v.slice(1 until bins - 1).max() }.coerceAtLeast(1f)
        fun plot(v: FloatArray, c: Color) {
            val p = Path().apply {
                moveTo(0f, size.height)
                for (i in 0 until bins) lineTo(size.width * i / (bins - 1), size.height * (1f - (v[i] / peak).coerceAtMost(1f) * 0.92f))
                lineTo(size.width, size.height)
                close()
            }
            drawPath(p, c, blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
        }
        plot(r, Color(0xA6FF4D4D))
        plot(g, Color(0xA64DDB6B))
        plot(b, Color(0xA64D8DFF))
        if (h.clippedShadows > 0.01f) drawCircle(Color(0xFF4D8DFF), 3.dp.toPx(), Offset(7.dp.toPx(), 7.dp.toPx()))
        if (h.clippedHighlights > 0.01f) drawCircle(Ink.Record, 3.dp.toPx(), Offset(size.width - 7.dp.toPx(), 7.dp.toPx()))
    }
}

/** One contextual hint at a time: a scanned code, darkness, or a missing portrait subject. */
@Composable
internal fun Hints(vm: CameraViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val code by vm.code.collectAsStateWithLifecycle()
    val dark by vm.dark.collectAsStateWithLifecycle()
    val person by vm.personFound.collectAsStateWithLifecycle()
    val recording by vm.engine.recordingState.collectAsStateWithLifecycle()
    val found = code
    when {
        recording != null -> Unit
        found != null -> Chip(
            if (found.isLink) Uri.parse(found.text).host ?: found.text else if (found.isWifi) stringResource(R.string.code_wifi) else found.text.take(40),
            icon = Icons.Code, tint = Ink.Accent, onClick = { openCode(context, found); vm.dismissCode() },
        )
        settings.mode == CameraMode.PORTRAIT && !person -> Chip(stringResource(R.string.portrait_hint), icon = Icons.Person)
        settings.mode == CameraMode.PHOTO && dark -> Chip(stringResource(R.string.night_hint), icon = Icons.Moon, tint = Ink.Accent, onClick = { vm.setMode(CameraMode.NIGHT) })
        settings.mode == CameraMode.NIGHT -> Chip(stringResource(R.string.night_tip), icon = Icons.Moon)
    }
}

private fun openCode(context: android.content.Context, code: ScannedCode) {
    runCatching {
        when {
            code.isLink -> context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(code.text)).addCategory(Intent.CATEGORY_BROWSABLE))
            else -> {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", code.text))
                if (code.isWifi) context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            }
        }
    }
}

/** Lens buttons that open into a dial when dragged. */
@Composable
internal fun ZoomControl(vm: CameraViewModel) {
    val zoom by vm.engine.zoom.collectAsStateWithLifecycle()
    val caps by vm.engine.caps.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    var dialing by remember { mutableStateOf(false) }
    var released by remember { mutableIntStateOf(0) }
    LaunchedEffect(released) { delay(900); dialing = false }
    val pixels = with(LocalDensity.current) { 110.dp.toPx() }
    Box(
        Modifier.pointerInput(caps) {
            var z = 1f
            var tick = 0
            detectHorizontalDragGestures(
                onDragStart = { z = vm.engine.zoom.value; dialing = true; tick = (ln(z) * 12).roundToInt() },
                onDragEnd = { released++ }, onDragCancel = { released++ },
            ) { change, dx ->
                change.consume()
                z = (z * exp(-dx / pixels)).coerceIn(caps.minZoom, caps.maxZoom)
                vm.setZoom(z)
                val t = (ln(z) * 12).roundToInt()
                if (t != tick) { tick = t; haptics?.tick() }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.animation.AnimatedVisibility(dialing, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.size(280.dp, 58.dp).clip(CircleShape).background(Color(0x8C000000)), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val mid = size.width / 2
                    val from = (ln(caps.minZoom) * 12).roundToInt()
                    val to = (ln(caps.maxZoom) * 12).roundToInt()
                    for (i in from..to) {
                        val x = mid + (i / 12f - ln(zoom)) * pixels
                        if (x < 0 || x > size.width) continue
                        val fade = 1f - abs(x - mid) / mid
                        drawLine(Color.White.copy(alpha = 0.6f * fade), Offset(x, size.height * 0.68f), Offset(x, size.height * 0.84f), 1.2.dp.toPx())
                    }
                    for (stop in caps.zoomStops) {
                        val x = mid + (ln(stop) - ln(zoom)) * pixels
                        if (x > 0 && x < size.width) drawCircle(Color.White, 2.4.dp.toPx(), Offset(x, size.height * 0.56f))
                    }
                    drawLine(Ink.Accent, Offset(mid, size.height * 0.62f), Offset(mid, size.height * 0.9f), 2.dp.toPx(), StrokeCap.Round)
                }
                Txt(zoomLabel(zoom), Modifier.align(Alignment.TopCenter).padding(top = 8.dp), size = 14.sp, color = Ink.Accent, weight = FontWeight.SemiBold, tabular = true)
            }
        }
        androidx.compose.animation.AnimatedVisibility(!dialing, enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.clip(CircleShape).background(Color(0x59000000)).padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                val current = caps.zoomStops.lastOrNull { zoom >= it - 0.04f } ?: caps.zoomStops.first()
                for (stop in caps.zoomStops) {
                    val on = stop == current
                    val label = zoomLabel(if (on) zoom else stop)
                    val description = stringResource(R.string.zoom_to, zoomLabel(stop))
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { haptics?.tap(); vm.zoomTo(stop) }.semantics { contentDescription = description },
                        contentAlignment = Alignment.Center,
                    ) {
                        val s by animateFloatAsState(if (on) 38f else 28f, spring(0.6f, 500f), label = "stop")
                        Box(Modifier.size(s.dp).clip(CircleShape).background(Color(0x8C1C1C1F)), contentAlignment = Alignment.Center) {
                            Txt(label, size = if (on) 13.sp else 11.sp, color = if (on) Ink.Accent else Ink.Text, weight = FontWeight.SemiBold, tabular = true, lines = 1)
                        }
                    }
                }
            }
        }
    }
}

private fun zoomLabel(z: Float): String {
    val rounded = (z * 10).roundToInt() / 10f
    val text = if (rounded % 1f == 0f) rounded.toInt().toString() else String.format(Locale.getDefault(), "%.1f", rounded)
    return "$text×"
}

@Composable
private fun RecordingTimer(vm: CameraViewModel, modifier: Modifier) {
    val state by vm.engine.recordingState.collectAsStateWithLifecycle()
    val r = state ?: return
    val settings by vm.settings.collectAsStateWithLifecycle()
    Row(
        modifier.clip(RoundedCornerShape(8.dp)).background(if (r.paused) Color(0xB3141416) else Ink.Record).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val seconds = r.durationNs / 1_000_000_000
        val time = String.format(Locale.ROOT, if (seconds >= 3600) "%d:%02d:%02d" else "%2\$02d:%3\$02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        Txt(time, size = 16.sp, weight = FontWeight.SemiBold, tabular = true)
        if (settings.mode == CameraMode.VIDEO && settings.microphone) {
            var level by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(r.level) { level = maxOf(r.level, level * 0.7f) }
            Canvas(Modifier.size(30.dp, 12.dp)) {
                // Loudness is perceived logarithmically.
                val lit = ((ln(level * 60f + 1f) / ln(61f)) * 6).roundToInt()
                for (i in 0 until 6) drawRoundRect(Color.White.copy(alpha = if (i < lit) 1f else 0.3f), Offset(i * size.width / 6, 0f), Size(size.width / 9, size.height), CornerRadius(2f))
            }
        }
    }
}

@Composable
private fun Countdown(vm: CameraViewModel, modifier: Modifier) {
    val left by vm.countdown.collectAsStateWithLifecycle()
    val n = left ?: return
    val pop = remember(n) { Animatable(1.25f) }
    LaunchedEffect(n) { pop.animateTo(1f, tween(260)) }
    Txt("$n", modifier, size = (120 * pop.value).sp, weight = FontWeight.Light, tabular = true)
}

@Composable
private fun MergeRing(vm: CameraViewModel, modifier: Modifier) {
    val state by vm.merge.collectAsStateWithLifecycle()
    val m = state ?: return
    val share by animateFloatAsState(m.share, tween(200), label = "merge")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Canvas(Modifier.size(76.dp)) {
            val w = 4.dp.toPx()
            drawCircle(Color.White.copy(alpha = 0.25f), style = Stroke(w))
            drawArc(Ink.Accent, -90f, 360f * share, false, style = Stroke(w, cap = StrokeCap.Round))
        }
        if (m.kind == ShotKind.NIGHT) Chip(stringResource(R.string.hold_still))
    }
}

@Composable
private fun ProblemCard(problem: CameraProblem, modifier: Modifier) {
    val text = when (problem) {
        CameraProblem.NONE_FOUND -> R.string.camera_missing
        CameraProblem.IN_USE -> R.string.camera_in_use
        CameraProblem.DISABLED -> R.string.camera_disabled
        CameraProblem.FAILED -> R.string.camera_failed
    }
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Glyph(Icons.Info, tint = Ink.Muted, size = 32.dp)
        Txt(stringResource(text), color = Ink.Muted, align = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
