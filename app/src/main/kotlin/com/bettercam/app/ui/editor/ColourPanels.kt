package com.bettercam.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bettercam.app.R
import com.bettercam.app.ui.kit.Choices
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.PercentRuler
import com.bettercam.app.ui.kit.Txt
import com.bettercam.imaging.ColorMath
import com.bettercam.imaging.ColorRecipe
import com.bettercam.imaging.ColorTransform
import com.bettercam.imaging.CurvePoint
import com.bettercam.imaging.GradeWheel
import com.bettercam.imaging.HslBand
import com.bettercam.imaging.ToneCurve
import kotlin.math.hypot

// ---- curves ----

private enum class Channel(val color: Color) { ALL(Color.White), RED(Color(0xFFFF5C57)), GREEN(Color(0xFF5FD37A)), BLUE(Color(0xFF5C9DFF)) }

private fun ColorRecipe.points(c: Channel) = when (c) { Channel.ALL -> curve; Channel.RED -> curveRed; Channel.GREEN -> curveGreen; Channel.BLUE -> curveBlue }
private fun ColorRecipe.with(c: Channel, p: List<CurvePoint>) = when (c) {
    Channel.ALL -> copy(curve = p)
    Channel.RED -> copy(curveRed = p)
    Channel.GREEN -> copy(curveGreen = p)
    Channel.BLUE -> copy(curveBlue = p)
}

private val STRAIGHT = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))

/** Tap the line to add a point, drag to bend, drag a point far off the grid to remove it. */
@Composable
internal fun CurvePanel(model: EditorModel) {
    var channel by rememberSaveable { mutableStateOf(Channel.ALL) }
    val color = model.recipe.color
    val current by rememberUpdatedState(color.points(channel).ifEmpty { STRAIGHT })
    val haptics = LocalHaptics.current
    val names = mapOf(Channel.ALL to stringResource(R.string.curve_all), Channel.RED to "R", Channel.GREEN to "G", Channel.BLUE to "B")
    val label = stringResource(R.string.tool_curves)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            Modifier.size(260.dp, 180.dp).padding(6.dp).semantics { contentDescription = label }.pointerInput(channel) {
                val reach = 26.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun norm(p: Offset) = CurvePoint((p.x / size.width).coerceIn(0f, 1f), (1f - p.y / size.height).coerceIn(0f, 1f))
                    fun distance(q: CurvePoint) = hypot(q.x * size.width - down.position.x, (1f - q.y) * size.height - down.position.y)
                    var points = current
                    var index = points.indices.minBy { distance(points[it]) }
                    if (distance(points[index]) > reach) {
                        val fresh = norm(down.position)
                        if (points.size >= 8 || points.any { kotlin.math.abs(it.x - fresh.x) < 0.03f }) return@awaitEachGesture
                        points = (points + fresh).sortedBy { it.x }
                        index = points.indexOf(fresh)
                        haptics?.tap()
                    }
                    fun push(list: List<CurvePoint>) = model.change { r -> r.copy(color = r.color.with(channel, if (list == STRAIGHT) emptyList() else list)) }
                    push(points)
                    drag(down.id) { c ->
                        c.consume()
                        val end = index == 0 || index == points.lastIndex
                        val away = c.position.y < -40.dp.toPx() || c.position.y > size.height + 40.dp.toPx()
                        if (away && !end) {
                            push(points.filterIndexed { i, _ -> i != index })
                        } else {
                            val p = norm(c.position)
                            // Points keep their order; the ends slide only along their edge.
                            val x = when (index) {
                                0 -> p.x.coerceIn(0f, points[1].x - 0.03f)
                                points.lastIndex -> p.x.coerceIn(points[index - 1].x + 0.03f, 1f)
                                else -> p.x.coerceIn(points[index - 1].x + 0.03f, points[index + 1].x - 0.03f)
                            }
                            points = points.toMutableList().also { it[index] = CurvePoint(x, p.y) }
                            push(points)
                        }
                    }
                    model.commit()
                }
            },
        ) {
            for (i in 0..4) {
                drawLine(Ink.Line, Offset(size.width * i / 4, 0f), Offset(size.width * i / 4, size.height), 1f)
                drawLine(Ink.Line, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1f)
            }
            drawLine(Ink.Faint, Offset(0f, size.height), Offset(size.width, 0f), 1f)
            for (c in Channel.entries.filter { it != channel } + channel) {
                val pts = color.points(c)
                if (pts.isEmpty() && c != channel) continue
                val curve = ToneCurve.of(pts)
                val path = Path()
                for (i in 0..100) {
                    val x = i / 100f
                    val y = curve?.at(x) ?: x
                    if (i == 0) path.moveTo(0f, size.height * (1 - y)) else path.lineTo(size.width * x, size.height * (1 - y))
                }
                drawPath(path, c.color.copy(alpha = if (c == channel) 1f else 0.35f), style = Stroke(2.dp.toPx()))
            }
            for (p in current) {
                drawCircle(Ink.Black, 7.dp.toPx(), Offset(p.x * size.width, (1 - p.y) * size.height))
                drawCircle(channel.color, 5.dp.toPx(), Offset(p.x * size.width, (1 - p.y) * size.height))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choices(Channel.entries, channel, { names.getValue(it) }, { channel = it })
            IconButton(Icons.Reset, stringResource(R.string.reset), { model.apply { r -> r.copy(color = r.color.with(channel, emptyList())) } }, enabled = color.points(channel).isNotEmpty())
        }
    }
}

// ---- colour mixer ----

/** The band's colour as the engine sees it. */
private fun swatch(hue: Float, chroma: Float = 0.15f, light: Float = 0.7f): Color {
    val c = floatArrayOf(light, chroma * ColorMath.cosDeg(hue), chroma * ColorMath.sinDeg(hue))
    ColorMath.oklabToLinear(c)
    ColorMath.fitGamut(c)
    return Color(ColorMath.toEncoded(c[0]), ColorMath.toEncoded(c[1]), ColorMath.toEncoded(c[2]))
}

private val BAND_NAMES = listOf(R.string.c_red, R.string.c_orange, R.string.c_yellow, R.string.c_green, R.string.c_aqua, R.string.c_blue, R.string.c_purple, R.string.c_magenta)

@Composable
internal fun MixerPanel(model: EditorModel) {
    var band by rememberSaveable { mutableIntStateOf(0) }
    val haptics = LocalHaptics.current
    val colors = remember { ColorTransform.BAND_HUES.map { swatch(it) } }
    fun edit(block: (HslBand) -> HslBand) = model.change { r -> r.copy(color = r.color.copy(hsl = r.color.hsl.mapIndexed { i, b -> if (i == band) block(b) else b })) }
    val now = model.recipe.color.hsl[band]
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in 0 until 8) {
                val name = stringResource(BAND_NAMES[i])
                Box(Modifier.size(40.dp).selectable(i == band, null, null, role = Role.RadioButton) { haptics?.tick(); band = i }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(if (i == band) 32.dp else 26.dp).clip(CircleShape).background(colors[i]).then(if (i == band) Modifier.border(2.5.dp, Color.White, CircleShape) else Modifier))
                    if (!model.recipe.color.hsl[i].isNeutral) Box(Modifier.align(Alignment.BottomCenter).size(5.dp).clip(CircleShape).background(Ink.Accent))
                }
            }
        }
        androidx.compose.runtime.key(band) {
            Slider(R.string.hue, now.hue, model) { v -> edit { it.copy(hue = v) } }
            Slider(R.string.p_saturation, now.sat, model) { v -> edit { it.copy(sat = v) } }
            Slider(R.string.luminance, now.lum, model) { v -> edit { it.copy(lum = v) } }
        }
    }
}

@Composable
private fun Slider(name: Int, value: Float, model: EditorModel, range: ClosedFloatingPointRange<Float> = -1f..1f, onValue: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(stringResource(name), Modifier.weight(0.9f), size = 13.sp, color = Ink.Muted, lines = 1)
        PercentRuler(value, range, onValue, stringResource(name), Modifier.weight(2.6f), onSettled = model::commit)
        Txt("${(value * 100).toInt()}", Modifier.weight(0.5f), size = 13.sp, color = if (value != 0f) Ink.Accent else Ink.Muted, tabular = true, align = androidx.compose.ui.text.style.TextAlign.End)
    }
}

// ---- colour grading ----

private enum class Zone { SHADOWS, MIDS, HIGHLIGHTS }

@Composable
internal fun GradePanel(model: EditorModel) {
    var zone by rememberSaveable { mutableStateOf(Zone.SHADOWS) }
    val c = model.recipe.color
    val wheel = when (zone) { Zone.SHADOWS -> c.shadows; Zone.MIDS -> c.midtones; Zone.HIGHLIGHTS -> c.highlights }
    fun edit(w: GradeWheel) = model.change { r ->
        r.copy(color = when (zone) { Zone.SHADOWS -> r.color.copy(shadows = w); Zone.MIDS -> r.color.copy(midtones = w); Zone.HIGHLIGHTS -> r.color.copy(highlights = w) })
    }
    val now by rememberUpdatedState(wheel)
    val sweep = remember { (0..24).map { swatch(it * 15f, 0.13f, 0.68f) } }
    val label = stringResource(R.string.tool_grade)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Canvas(
            Modifier.size(148.dp).semantics { contentDescription = label }.pointerInput(zone) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun at(p: Offset) {
                        val d = p - Offset(size.width / 2f, size.height / 2f)
                        // Screen y points down, hue angles run counter-clockwise.
                        val amount = (hypot(d.x, d.y) / (size.width / 2f)).coerceAtMost(1f)
                        edit(now.copy(hue = ColorMath.hueDegrees(d.x, -d.y), amount = if (amount < 0.06f) 0f else amount))
                    }
                    at(down.position)
                    drag(down.id) { it.consume(); at(it.position) }
                    model.commit()
                }
            },
        ) {
            val r = size.minDimension / 2
            drawCircle(Brush.sweepGradient(sweep.reversed()), r)
            drawCircle(Brush.radialGradient(listOf(Color(0xFF8A8A8E), Color(0x008A8A8E)), radius = r), r)
            val at = center + Offset(ColorMath.cosDeg(wheel.hue), -ColorMath.sinDeg(wheel.hue)) * (r * wheel.amount)
            drawCircle(Color.Black.copy(alpha = 0.4f), 10.dp.toPx(), at)
            drawCircle(Color.White, 7.5.dp.toPx(), at)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val names = mapOf(Zone.SHADOWS to stringResource(R.string.p_shadows), Zone.MIDS to stringResource(R.string.midtones), Zone.HIGHLIGHTS to stringResource(R.string.p_highlights))
            Choices(Zone.entries, zone, { names.getValue(it) }, { zone = it })
            Txt(stringResource(R.string.luminance), size = 12.sp, color = Ink.Muted)
            androidx.compose.runtime.key(zone) { PercentRuler(wheel.lum, -1f..1f, { edit(wheel.copy(lum = it)) }, stringResource(R.string.luminance), Modifier.clip(RoundedCornerShape(8.dp)), onSettled = model::commit) }
            IconButton(Icons.Reset, stringResource(R.string.reset), { edit(GradeWheel()); model.commit() }, enabled = !wheel.isNeutral)
        }
    }
}
