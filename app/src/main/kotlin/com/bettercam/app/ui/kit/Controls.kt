package com.bettercam.app.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun Glyph(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = Ink.Text, size: Dp = 24.dp) =
    Image(icon, null, modifier.size(size), colorFilter = ColorFilter.tint(tint))

/** Shrinks a touch while pressed; the app's one press effect, used everywhere instead of ripples. */
@Composable
fun Modifier.press(source: MutableInteractionSource, amount: Float = 0.9f): Modifier {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) amount else 1f, spring(dampingRatio = 0.6f, stiffness = 900f), label = "press")
    return scale(s)
}

@Composable
fun IconButton(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    active: Boolean = false, enabled: Boolean = true, rotation: Float = 0f, filled: Boolean = false, size: Dp = 48.dp,
) {
    val source = remember { MutableInteractionSource() }
    val haptics = LocalHaptics.current
    Box(
        modifier.size(size).press(source).alpha(if (enabled) 1f else 0.35f).clip(CircleShape)
            .background(if (filled) Ink.Raised else Color.Transparent)
            .clickable(source, null, enabled, role = Role.Button) { haptics?.tap(); onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, Modifier.rotate(rotation), if (active) Ink.Accent else Ink.Text) }
}

@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, primary: Boolean = false, enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.press(source, 0.96f).alpha(if (enabled) 1f else 0.4f).height(48.dp).clip(CircleShape)
            .background(if (primary) Ink.Accent else Ink.Raised)
            .clickable(source, null, enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (primary) Ink.Black else Ink.Text
        if (icon != null) Glyph(icon, tint = ink, size = 20.dp)
        Txt(text, color = ink, weight = FontWeight.SemiBold, lines = 1)
    }
}

/** Makes a whole settings row work as its switch, for fingers and for screen readers. */
@Composable
fun Modifier.switchRow(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit): Modifier {
    val haptics = LocalHaptics.current
    return toggleable(checked, remember { MutableInteractionSource() }, null, enabled, Role.Switch) { haptics?.tap(); onChange(it) }
}

/** Only the picture of a switch; the row around it takes the taps, see [switchRow]. */
@Composable
fun Switch(checked: Boolean, enabled: Boolean = true) {
    val track by animateColorAsState(if (checked) Ink.Accent else Ink.Line, label = "track")
    val x by animateDpAsState(if (checked) 22.dp else 2.dp, spring(0.75f, 700f), label = "thumb")
    Box(Modifier.size(56.dp, 48.dp).alpha(if (enabled) 1f else 0.4f), contentAlignment = Alignment.Center) {
        Box(Modifier.size(50.dp, 30.dp).clip(CircleShape).background(track)) {
            Box(Modifier.offset { IntOffset(x.roundToPx(), 2.dp.roundToPx()) }.size(26.dp).clip(CircleShape).background(Color.White))
        }
    }
}

/** A row of mutually exclusive choices. Scrolls when the labels do not fit. */
@Composable
fun <T> Choices(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, enabled: (T) -> Boolean = { true }) {
    val haptics = LocalHaptics.current
    Row(modifier.clip(RoundedCornerShape(12.dp)).background(Ink.Raised).horizontalScroll(rememberScrollState()).padding(3.dp)) {
        for (option in options) {
            val on = option == selected
            val fill by animateColorAsState(if (on) Color(0xFF45454C) else Color.Transparent, label = "choice")
            Box(
                Modifier.height(38.dp).clip(RoundedCornerShape(9.dp)).background(fill).alpha(if (enabled(option)) 1f else 0.35f)
                    .selectable(on, remember { MutableInteractionSource() }, null, enabled(option), Role.RadioButton) { haptics?.tick(); onSelect(option) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Txt(label(option), size = 14.sp, color = if (on) Ink.Text else Ink.Muted, weight = if (on) FontWeight.SemiBold else FontWeight.Normal, lines = 1) }
        }
    }
}

/**
 * The precision control of the whole app: a ruler that slides under a fixed needle, one haptic tick per step.
 * Values are step indices, so callers can put any scale behind it: f-stops, ISO, seconds, percent.
 */
@Composable
fun Ruler(
    index: Int, count: Int, onIndex: (Int) -> Unit, name: String, valueText: String, modifier: Modifier = Modifier,
    /** Every n-th tick is tall. */
    major: Int = 5,
    /** A dot marks the neutral position. */
    origin: Int? = null,
    spacing: Dp = 9.dp,
    onSettled: () -> Unit = {},
) {
    val step = with(LocalDensity.current) { spacing.toPx() }
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val change by rememberUpdatedState(onIndex)
    var position by remember { mutableFloatStateOf(index.toFloat()) }
    var shown by remember { mutableIntStateOf(index) }
    var busy by remember { mutableStateOf(false) }
    var fling by remember { mutableStateOf<Job?>(null) }
    val last = count - 1

    fun moveTo(p: Float) {
        position = p.coerceIn(0f, last.toFloat())
        val i = position.roundToInt()
        if (i != shown) {
            shown = i
            haptics?.tick()
            change(i)
        }
    }
    LaunchedEffect(index, count) {
        if (!busy && index != shown) {
            shown = index
            Animatable(position).animateTo(index.toFloat(), spring(stiffness = 500f)) { position = value }
        }
    }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val sign = if (rtl) -1f else 1f
    Canvas(
        modifier.fillMaxWidth().height(48.dp)
            .draggable(
                rememberDraggableState { moveTo(position - it / step * sign) }, Orientation.Horizontal,
                onDragStarted = { fling?.cancel(); busy = true },
                onDragStopped = { velocity ->
                    fling = scope.launch {
                        try {
                            Animatable(position).animateDecay(-velocity * sign / step, exponentialDecay(2.2f)) { moveTo(value) }
                            Animatable(position).animateTo(shown.toFloat(), spring(stiffness = 700f)) { position = value }
                        } finally {
                            busy = false
                            onSettled()
                        }
                    }
                },
            )
            .semantics {
                contentDescription = name
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..last.toFloat().coerceAtLeast(1f), (count - 2).coerceAtLeast(0))
                setProgress { v -> change(v.roundToInt().coerceIn(0, last)); true }
            },
    ) {
        val centre = size.width / 2
        val reach = (centre / step).toInt() + 1
        val here = position.roundToInt()
        for (i in maxOf(0, here - reach)..minOf(last, here + reach)) {
            val x = centre + (i - position) * step * sign
            val fade = (1f - abs(x - centre) / centre).coerceIn(0f, 1f)
            val tall = i % major == 0
            val h = (if (tall) 16.dp else 9.dp).toPx()
            drawLine(Color.White.copy(alpha = fade * if (tall) 0.95f else 0.5f), Offset(x, size.height / 2 - h / 2), Offset(x, size.height / 2 + h / 2), 1.4.dp.toPx(), StrokeCap.Round)
            if (i == origin) drawCircle(Color.White.copy(alpha = fade), 2.2.dp.toPx(), Offset(x, size.height / 2 - 15.dp.toPx()))
        }
        drawLine(Ink.Accent, Offset(centre, size.height / 2 - 13.dp.toPx()), Offset(centre, size.height / 2 + 13.dp.toPx()), 2.4.dp.toPx(), StrokeCap.Round)
    }
}

/** A ruler for a plain range such as -100..100 percent. */
@Composable
fun PercentRuler(value: Float, range: ClosedFloatingPointRange<Float>, onValue: (Float) -> Unit, name: String, modifier: Modifier = Modifier, step: Float = 0.01f, onSettled: () -> Unit = {}) {
    val count = ((range.endInclusive - range.start) / step).roundToInt() + 1
    val index = ((value - range.start) / step).roundToInt().coerceIn(0, count - 1)
    Ruler(
        index, count, { onValue((range.start + it * step).let { v -> if (abs(v) < step / 2) 0f else v }) }, name, "${(value * 100).roundToInt()}", modifier,
        major = 10, origin = (-range.start / step).roundToInt().takeIf { range.start < 0f }, spacing = 6.dp, onSettled = onSettled,
    )
}

/** Short status chip over the viewfinder. */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, tint: Color = Ink.Text, onClick: (() -> Unit)? = null) {
    Row(
        modifier.clip(CircleShape).background(Color(0xB3141416))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = if (onClick != null) 12.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Glyph(icon, tint = tint, size = 18.dp)
        Txt(text, size = 14.sp, color = tint, weight = FontWeight.Medium, lines = 1)
    }
}
