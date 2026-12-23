package com.bettercam.app.ui.camera

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bettercam.app.R
import com.bettercam.app.app
import com.bettercam.app.camera.CameraCaps
import com.bettercam.app.camera.CameraViewModel
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.PercentRuler
import com.bettercam.app.ui.kit.Ruler
import com.bettercam.app.ui.kit.Switch
import com.bettercam.app.ui.kit.Txt
import com.bettercam.app.ui.kit.switchRow
import com.bettercam.imaging.Look
import com.bettercam.imaging.LookCategory
import com.bettercam.imaging.Looks
import com.bettercam.imaging.PhotoFrame
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// ---- looks ----

@Composable
fun categoryName(c: LookCategory) = stringResource(
    when (c) {
        LookCategory.ESSENTIAL -> R.string.looks_essential
        LookCategory.INSTANT -> R.string.looks_instant
        LookCategory.FILM -> R.string.looks_film
        LookCategory.CINEMA -> R.string.looks_cinema
        LookCategory.MOOD -> R.string.looks_mood
        LookCategory.MONO -> R.string.looks_mono
        LookCategory.CUSTOM -> R.string.looks_custom
    },
)

/** Shared by the camera and the editor. */
@Composable
fun LookStrip(looks: List<Look>, selected: String, thumbs: Map<String, ImageBitmap>, onSelect: (Look) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHaptics.current
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { looks.indexOfFirst { it.id == selected }.takeIf { it > 1 }?.let { list.scrollToItem(it - 1) } }
    val present = remember(looks) { LookCategory.entries.filter { c -> looks.any { it.category == c } } }
    var jump by remember { mutableStateOf<LookCategory?>(null) }
    LaunchedEffect(jump) { jump?.let { c -> list.animateScrollToItem(looks.indexOfFirst { it.category == c }); jump = null } }
    val here = looks.getOrNull(list.firstVisibleItemIndex)?.category
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            for (c in present) Box(
                Modifier.height(40.dp).selectable(c == here, null, null, role = Role.Tab) { haptics?.tick(); jump = c }.padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Txt(categoryName(c), size = 13.sp, color = if (c == here) Ink.Text else Ink.Muted, weight = FontWeight.Medium) }
        }
        LazyRow(state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(looks, key = { it.id }) { look ->
                val on = look.id == selected
                Column(
                    Modifier.width(70.dp).selectable(on, null, null, role = Role.RadioButton) { haptics?.tick(); onSelect(look) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        Modifier.size(70.dp).then(if (on) Modifier.border(2.dp, Ink.Accent, RoundedCornerShape(14.dp)) else Modifier).padding(3.dp)
                            .clip(RoundedCornerShape(11.dp)).background(Ink.Raised),
                    ) { thumbs[look.id]?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
                    Txt(if (look.id == "original") stringResource(R.string.look_original) else look.name, size = 11.sp, color = if (on) Ink.Accent else Ink.Muted, lines = 1, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

private enum class Shelf { LOOKS, FRAMES, STYLE }

@Composable
fun LooksTray(vm: CameraViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val custom by LocalContext.current.app.looks.customLooks.collectAsStateWithLifecycle()
    val thumbs by vm.lookThumbs.collectAsStateWithLifecycle()
    var shelf by rememberSaveable { mutableStateOf(Shelf.LOOKS) }
    // Video has no paper to print on.
    if (settings.mode.isVideo && shelf == Shelf.FRAMES) shelf = Shelf.LOOKS
    val styled = settings.tone != 0f || settings.warmth != 0f
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedContent(
            shelf, label = "shelf", contentAlignment = Alignment.Center,
            transitionSpec = {
                val way = if (targetState > initialState) 1 else -1
                (fadeIn(tween(200, 50)) + slideInHorizontally(spring(0.9f, 420f)) { it / 6 * way }) togetherWith (fadeOut(tween(110)) + slideOutHorizontally(tween(160)) { -it / 8 * way }) using SizeTransform(clip = false) { _, _ -> spring(0.9f, 420f) }
            },
        ) { now ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                when (now) {
                    Shelf.LOOKS -> LookStrip(remember(custom) { Looks.all + custom }, settings.lookId, thumbs, { look -> vm.update { it.copy(lookId = look.id, lookIntensity = 1f) } })
                    Shelf.FRAMES -> FrameStrip(settings.frame, thumbs[settings.lookId] ?: thumbs["original"]) { f -> vm.update { it.copy(frame = f) } }
                    Shelf.STYLE -> StylePad(settings.tone, settings.warmth, { t, w -> vm.update { it.copy(tone = t, warmth = w) } }, Modifier.padding(vertical = 6.dp))
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(50.dp), verticalAlignment = Alignment.CenterVertically) {
                    when (now) {
                        Shelf.LOOKS -> if (settings.lookId != "original") {
                            Txt("${(settings.lookIntensity * 100).roundToInt()}", Modifier.width(38.dp), size = 14.sp, color = Ink.Accent, tabular = true, weight = FontWeight.SemiBold)
                            PercentRuler(settings.lookIntensity, 0f..1f, { v -> vm.update { it.copy(lookIntensity = v) } }, stringResource(R.string.intensity), Modifier.weight(1f))
                        }
                        Shelf.FRAMES -> Row(
                            Modifier.fillMaxWidth().switchRow(settings.frameDate, settings.frame.dated) { v -> vm.update { it.copy(frameDate = v) } },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Txt(stringResource(R.string.frame_date), Modifier.weight(1f), size = 14.sp, color = if (settings.frame.dated) Ink.Text else Ink.Faint)
                            Switch(settings.frameDate, settings.frame.dated)
                        }
                        Shelf.STYLE -> {
                            Txt(stringResource(R.string.style_hint), Modifier.weight(1f), size = 13.sp, color = Ink.Muted)
                            IconButton(Icons.Reset, stringResource(R.string.reset), { vm.update { it.copy(tone = 0f, warmth = 0f) } }, enabled = styled)
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            IconButton(Icons.Looks, stringResource(R.string.looks), { shelf = Shelf.LOOKS }, active = shelf == Shelf.LOOKS)
            if (!settings.mode.isVideo) IconButton(Icons.Frame, stringResource(R.string.frames), { shelf = Shelf.FRAMES }, active = shelf == Shelf.FRAMES)
            IconButton(Icons.Palette, stringResource(R.string.style_pad), { shelf = Shelf.STYLE }, active = shelf == Shelf.STYLE)
        }
    }
}

/** Only paper with room at the bottom takes a date. */
private val PhotoFrame.dated get() = this != PhotoFrame.NONE && this != PhotoFrame.BORDER && this != PhotoFrame.FILM

/** Two dimensions under one finger: warmth sideways, lightness upwards. */
@Composable
private fun StylePad(tone: Float, warmth: Float, onChange: (Float, Float) -> Unit, modifier: Modifier) {
    val haptics = LocalHaptics.current
    val label = stringResource(R.string.style_pad)
    Box(
        modifier.size(220.dp, 118.dp).clip(RoundedCornerShape(18.dp)).semantics { contentDescription = label }
            .background(Brush.horizontalGradient(listOf(Color(0xFF3F6FA8), Color(0xFF77777A), Color(0xFFC98A45))))
            .background(Brush.verticalGradient(listOf(Color(0x80FFFFFF), Color.Transparent, Color(0xB3000000))))
            .pointerInput(Unit) {
                fun at(p: Offset) {
                    // A small magnetic zone makes neutral easy to find.
                    fun snap(v: Float) = if (abs(v) < 0.07f) 0f else (v * 50).roundToInt() / 50f
                    onChange(snap((1f - p.y / size.height * 2f).coerceIn(-1f, 1f)), snap((p.x / size.width * 2f - 1f).coerceIn(-1f, 1f)))
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    at(down.position)
                    haptics?.tick()
                    drag(down.id) { it.consume(); at(it.position) }
                }
            }
            .drawBehind {
                for (i in 1..9) for (j in 1..4) drawCircle(Color.White.copy(alpha = 0.25f), 1.4.dp.toPx(), Offset(size.width * i / 10, size.height * j / 5))
                val at = Offset((warmth + 1f) / 2f * size.width, (1f - tone) / 2f * size.height)
                val inside = Offset(at.x.coerceIn(12.dp.toPx(), size.width - 12.dp.toPx()), at.y.coerceIn(12.dp.toPx(), size.height - 12.dp.toPx()))
                drawCircle(Color.Black.copy(alpha = 0.35f), 12.dp.toPx(), inside)
                drawCircle(Color.White, 9.dp.toPx(), inside)
            },
    )
}

// ---- portrait ----

val APERTURES = listOf(1.4f, 1.6f, 1.8f, 2f, 2.2f, 2.5f, 2.8f, 3.2f, 3.5f, 4f, 4.5f, 5f, 5.6f, 6.3f, 7.1f, 8f, 9f, 10f, 11f, 13f, 14f, 16f)

@Composable
fun AperturePanel(vm: CameraViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val index = APERTURES.indexOfFirst { it >= s.aperture - 0.01f }.coerceAtLeast(0)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(Icons.Aperture, tint = Ink.Accent, size = 20.dp)
        Txt("ƒ${trim(APERTURES[index])}", Modifier.width(52.dp).padding(start = 8.dp), size = 14.sp, color = Ink.Accent, weight = FontWeight.SemiBold, tabular = true)
        Ruler(index, APERTURES.size, { i -> vm.update { it.copy(aperture = APERTURES[i]) } }, stringResource(R.string.aperture), "ƒ${trim(APERTURES[index])}", Modifier.weight(1f), major = 3, spacing = 14.dp)
    }
}

// ---- pro ----

private enum class ProDial { EV, ISO, SHUTTER, FOCUS, WHITE, TINT }

private val ISO_STEPS = listOf(25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 20000, 25600)

private val SHUTTER_STEPS: List<Pair<Long, String>> =
    listOf(16000, 12800, 10000, 8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400, 320, 250, 200, 160, 125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4)
        .map { 1_000_000_000L / it to "1/$it" } +
        listOf(0.3f, 0.4f, 0.5f, 0.6f, 0.8f, 1f, 1.3f, 1.6f, 2f, 2.5f, 3.2f, 4f, 5f, 6f, 8f, 10f, 13f, 15f, 20f, 25f, 30f).map { (it * 1e9f).toLong() to "${trim(it)}s" }

private fun trim(v: Float): String = if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.ROOT, "%.1f", v)

private fun nearestShutter(ns: Long) = SHUTTER_STEPS.minBy { abs(Math.log(it.first.toDouble() / ns.coerceAtLeast(1))) }.second

@Composable
fun ProPanel(vm: CameraViewModel, caps: CameraCaps) {
    val m by vm.manual.collectAsStateWithLifecycle()
    val r by vm.engine.readout.collectAsStateWithLifecycle()
    val ev by vm.ev.collectAsStateWithLifecycle()
    var dial by rememberSaveable { mutableStateOf(ProDial.EV) }
    val isos = remember(caps) { caps.iso?.let { range -> ISO_STEPS.filter { it in range.lower..range.upper } }.orEmpty() }
    val times = remember(caps) { caps.shutterNs?.let { range -> SHUTTER_STEPS.filter { it.first in range.lower..range.upper } }.orEmpty() }
    val autoText = stringResource(R.string.auto)

    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            @Composable fun cell(d: ProDial, name: String, value: String, manual: Boolean, enabled: Boolean) = ProCell(name, value, d == dial, manual, enabled) { dial = d }
            cell(ProDial.EV, "EV", signed(ev), ev != 0f, caps.evRange.last > 0 && !(m.iso != null && m.shutterNs != null))
            cell(ProDial.ISO, "ISO", "${m.iso ?: r.iso.takeIf { it > 0 } ?: "–"}", m.iso != null, isos.size > 1)
            cell(ProDial.SHUTTER, stringResource(R.string.pro_shutter), m.shutterNs?.let(::nearestShutter) ?: if (r.shutterNs > 0) nearestShutter(r.shutterNs) else "–", m.shutterNs != null, times.size > 1)
            cell(ProDial.FOCUS, stringResource(R.string.pro_focus), focusText(m.focus, caps.nearestFocus, r.focusDioptres), m.focus != null, caps.manualFocus)
            cell(ProDial.WHITE, stringResource(R.string.pro_white_balance), m.kelvin?.let { "${it}K" } ?: autoText, m.kelvin != null, caps.manualWhiteBalance)
            cell(ProDial.TINT, stringResource(R.string.tint), signed(m.tint * 10f), m.tint != 0f, caps.manualColour)
        }
        Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val isAuto = when (dial) {
                ProDial.EV -> ev == 0f
                ProDial.ISO -> m.iso == null
                ProDial.SHUTTER -> m.shutterNs == null
                ProDial.FOCUS -> m.focus == null
                ProDial.WHITE -> m.kelvin == null
                ProDial.TINT -> m.tint == 0f
            }
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).pointerInput(dial) {
                    detectTapGestures {
                        when (dial) {
                            ProDial.EV -> vm.setEv(0f)
                            ProDial.ISO -> vm.setManual(vm.manual.value.copy(iso = null))
                            ProDial.SHUTTER -> vm.setManual(vm.manual.value.copy(shutterNs = null))
                            ProDial.FOCUS -> vm.setManual(vm.manual.value.copy(focus = null))
                            ProDial.WHITE -> vm.setManual(vm.manual.value.copy(kelvin = null))
                            ProDial.TINT -> vm.setManual(vm.manual.value.copy(tint = 0f))
                        }
                    }
                }.semantics { contentDescription = autoText },
                contentAlignment = Alignment.Center,
            ) { Txt("A", size = 17.sp, weight = FontWeight.Bold, color = if (isAuto) Ink.Accent else Ink.Muted) }
            val wide = Modifier.weight(1f)
            when (dial) {
                ProDial.EV -> {
                    val limit = minOf(4f, caps.evRange.last * caps.evStep).coerceAtLeast(0.1f)
                    val steps = (limit * 3).roundToInt()
                    Ruler((ev * 3).roundToInt() + steps, steps * 2 + 1, { vm.setEv((it - steps) / 3f) }, "EV", signed(ev), wide, major = 3, origin = steps, spacing = 13.dp)
                }
                ProDial.ISO -> if (isos.size > 1) {
                    val now = m.iso ?: r.iso
                    val i = isos.indices.minBy { abs(isos[it] - now) }
                    Ruler(i, isos.size, { vm.setManual(vm.manual.value.copy(iso = isos[it])) }, "ISO", "${isos[i]}", wide, major = 3, spacing = 15.dp)
                }
                ProDial.SHUTTER -> if (times.size > 1) {
                    val now = (m.shutterNs ?: r.shutterNs).coerceAtLeast(1)
                    val i = times.indices.minBy { abs(Math.log(times[it].first.toDouble() / now)) }
                    Ruler(i, times.size, { vm.setManual(vm.manual.value.copy(shutterNs = times[it].first)) }, stringResource(R.string.pro_shutter), times[i].second, wide, major = 3, spacing = 13.dp)
                }
                ProDial.FOCUS -> {
                    val f = m.focus ?: kotlin.math.sqrt((r.focusDioptres / caps.nearestFocus.coerceAtLeast(0.01f)).coerceIn(0f, 1f))
                    Ruler((f * 100).roundToInt(), 101, { vm.setManual(vm.manual.value.copy(focus = it / 100f)) }, stringResource(R.string.pro_focus), focusText(m.focus, caps.nearestFocus, r.focusDioptres), wide, major = 10, spacing = 7.dp)
                }
                ProDial.WHITE -> Ruler(((m.kelvin ?: 5500) - 2000) / 100, 81, { vm.setManual(vm.manual.value.copy(kelvin = 2000 + it * 100)) }, stringResource(R.string.pro_white_balance), "${m.kelvin ?: 5500}K", wide, major = 10, spacing = 8.dp)
                ProDial.TINT -> Ruler((m.tint * 20).roundToInt() + 20, 41, { vm.setManual(vm.manual.value.let { c -> c.copy(tint = (it - 20) / 20f, kelvin = c.kelvin ?: 5500) }) }, stringResource(R.string.tint), signed(m.tint * 10), wide, major = 10, origin = 20)
            }
        }
    }
}

private fun signed(v: Float): String = if (abs(v) < 0.05f) "0" else String.format(Locale.ROOT, "%+.1f", v)

private fun focusText(manual: Float?, nearest: Float, now: Float): String {
    val dioptres = if (manual != null) manual * manual * nearest else now
    return when {
        nearest <= 0f -> "–"
        dioptres < 0.1f -> "∞"
        dioptres < 1f -> "${trim((10 / dioptres).roundToInt() / 10f)}m"
        else -> "${(100 / dioptres).roundToInt()}cm"
    }
}

@Composable
private fun ProCell(name: String, value: String, selected: Boolean, manual: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(min = 60.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) Color(0x26FFFFFF) else Color.Transparent)
            .selectable(selected, null, null, enabled, Role.Tab, onClick).padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt(name, size = 11.sp, color = if (enabled) Ink.Muted else Ink.Faint, weight = FontWeight.Medium, lines = 1)
        Txt(value, size = 14.sp, color = if (!enabled) Ink.Faint else if (manual) Ink.Accent else Ink.Text, weight = FontWeight.SemiBold, tabular = true, lines = 1)
    }
}
