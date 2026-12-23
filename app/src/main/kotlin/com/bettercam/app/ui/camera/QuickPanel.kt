package com.bettercam.app.ui.camera

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bettercam.app.R
import com.bettercam.app.camera.CameraCaps
import com.bettercam.app.camera.CameraViewModel
import com.bettercam.app.data.CameraMode
import com.bettercam.app.data.FlashSetting
import com.bettercam.app.data.GridStyle
import com.bettercam.app.data.HdrSetting
import com.bettercam.app.data.Metering
import com.bettercam.app.data.PhotoAspect
import com.bettercam.app.data.PhotoFormat
import com.bettercam.app.data.Processing
import com.bettercam.app.data.VideoSize
import com.bettercam.app.ui.kit.Choices
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.Txt
import com.bettercam.app.ui.kit.press

/** A round button of the panel. With [options] it opens a row of choices, without it acts at once. */
private class Tile(val icon: ImageVector, val name: String, val value: String, val active: Boolean, val tap: () -> Unit = {}, val options: (@Composable () -> Unit)? = null)

val VideoSize.label get() = when (this) { VideoSize.UHD -> "4K"; VideoSize.FHD -> "1080p"; VideoSize.HD -> "720p" }
val PhotoFormat.label get() = when (this) { PhotoFormat.JPEG -> "JPEG"; PhotoFormat.ULTRA_HDR -> "Ultra HDR"; PhotoFormat.RAW_JPEG -> "RAW+JPEG" }
fun seconds(v: Int) = "$v s"
fun bracketLabel(v: Float) = "±${v.toInt()} EV"

@Composable
fun gridName(g: GridStyle) = stringResource(
    when (g) { GridStyle.OFF -> R.string.off; GridStyle.THIRDS -> R.string.grid_thirds; GridStyle.GOLDEN -> R.string.grid_golden; GridStyle.SQUARE -> R.string.grid_square; GridStyle.DIAGONAL -> R.string.grid_diagonal },
)

@Composable
fun meteringName(m: Metering) = stringResource(when (m) { Metering.MATRIX -> R.string.metering_matrix; Metering.CENTRE -> R.string.metering_centre; Metering.SPOT -> R.string.metering_spot })

@Composable
fun processingName(p: Processing) = stringResource(if (p == Processing.NATURAL) R.string.processing_natural else R.string.processing_phone)

@Composable
fun QuickPanel(vm: CameraViewModel, caps: CameraCaps, maxHeight: Dp, onEdit: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val on = stringResource(R.string.on)
    val off = stringResource(R.string.off)
    val auto = stringResource(R.string.auto)
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }

    @Composable fun <T> pick(icon: ImageVector, name: String, all: List<T>, now: T, label: @Composable (T) -> String, neutral: T?, enabled: (T) -> Boolean = { true }, set: (T) -> Unit) =
        Tile(icon, name, label(now), now != neutral) { Choices(all, now, label, set, enabled = enabled) }
    fun flag(icon: ImageVector, name: String, value: Boolean, set: (Boolean) -> Unit) = Tile(icon, name, if (value) on else off, value, { set(!value) })

    // Tiles come and go with the mode, so each keeps its composition under its own key.
    val tiles = buildList {
        if (s.mode.isVideo) {
            add(pick(Icons.Aspect, stringResource(R.string.resolution), caps.videoSizes, caps.videoSize(s.videoSize), { it.label }, null) { v -> vm.update { it.copy(videoSize = v) } })
            if (s.mode == CameraMode.TIMELAPSE) add(pick(Icons.Speed, stringResource(R.string.speed), listOf(5, 15, 30, 60, 120), s.timelapse, { "$it×" }, null) { v -> vm.update { it.copy(timelapse = v) } })
            else {
                add(pick(Icons.Speed, stringResource(R.string.frame_rate), caps.videoFps, caps.videoFps(s.videoFps), { "$it" }, null) { v -> vm.update { it.copy(videoFps = v) } })
                add(flag(if (s.microphone) Icons.Mic else Icons.MicOff, stringResource(R.string.microphone), s.microphone) { v -> vm.update { it.copy(microphone = v) } })
            }
            if (caps.stabilization) add(flag(Icons.Steady, stringResource(R.string.stabilization), s.stabilize) { v -> vm.update { it.copy(stabilize = v) } })
        } else {
            add(pick(Icons.Aspect, stringResource(R.string.aspect), PhotoAspect.entries, s.aspect, { it.label }, PhotoAspect.FOUR_THREE) { v -> vm.update { it.copy(aspect = v) } })
            add(pick(Icons.Detail, stringResource(R.string.processing), Processing.entries, s.processing, { processingName(it) }, null) { v -> vm.update { it.copy(processing = v) } })
            if (s.mode == CameraMode.PHOTO) add(pick(Icons.Hdr, stringResource(R.string.hdr), HdrSetting.entries, s.hdr, { when (it) { HdrSetting.AUTO -> auto; HdrSetting.ON -> on; HdrSetting.OFF -> off } }, HdrSetting.AUTO) { v -> vm.update { it.copy(hdr = v) } })
            if (s.mode == CameraMode.PRO || (s.mode == CameraMode.PHOTO && caps.ultraHdr)) add(
                pick(
                    Icons.Gallery, stringResource(R.string.format), PhotoFormat.entries.filter { it != PhotoFormat.RAW_JPEG || s.mode == CameraMode.PRO }, s.format, { it.label }, PhotoFormat.JPEG,
                    { it == PhotoFormat.JPEG || (it == PhotoFormat.RAW_JPEG && caps.raw) || (it == PhotoFormat.ULTRA_HDR && caps.ultraHdr) },
                ) { v -> vm.update { it.copy(format = v) } },
            )
        }
        add(pick(Icons.Timer, stringResource(R.string.timer), listOf(0, 3, 5, 10), s.timerSeconds, { if (it == 0) off else seconds(it) }, 0) { v -> vm.update { it.copy(timerSeconds = v) } })
        if (!s.mode.isVideo) add(pick(Icons.Interval, stringResource(R.string.interval), listOf(0, 2, 5, 10, 30, 60), s.interval, { if (it == 0) off else seconds(it) }, 0) { v -> vm.update { it.copy(interval = v) } })
        if (s.mode == CameraMode.PRO) add(pick(Icons.Bracket, stringResource(R.string.bracket), listOf(0f, 1f, 2f, 3f), s.bracket, { if (it == 0f) off else bracketLabel(it) }, 0f) { v -> vm.update { it.copy(bracket = v) } })
        if (caps.meteringAreas) add(pick(Icons.Meter, stringResource(R.string.metering), Metering.entries, s.metering, { meteringName(it) }, Metering.MATRIX) { v -> vm.update { it.copy(metering = v) } })
        if (!s.mode.isVideo && caps.hasFlash) add(flag(Icons.Torch, stringResource(R.string.flash_torch), s.flash == FlashSetting.TORCH) { v -> vm.update { it.copy(flash = if (v) FlashSetting.TORCH else FlashSetting.AUTO) } })
        add(pick(Icons.Grid, stringResource(R.string.grid), GridStyle.entries, s.grid, { gridName(it) }, GridStyle.OFF) { v -> vm.update { it.copy(grid = v) } })
        if (vm.motion.available) add(flag(Icons.Level, stringResource(R.string.level), s.level) { v -> vm.update { it.copy(level = v) } })
        if (s.mode == CameraMode.PRO || s.mode.isVideo) {
            add(flag(Icons.Histogram, stringResource(R.string.histogram), s.histogram) { v -> vm.update { it.copy(histogram = v) } })
            add(flag(Icons.Zebra, stringResource(R.string.zebra), s.zebra) { v -> vm.update { it.copy(zebra = v) } })
            add(flag(Icons.Peaking, stringResource(R.string.peaking), s.peaking) { v -> vm.update { it.copy(peaking = v) } })
            add(flag(Icons.Palette, stringResource(R.string.false_colour), s.falseColour) { v -> vm.update { it.copy(falseColour = v) } })
        }
        add(Tile(Icons.Wand, stringResource(R.string.edit), "", false, onEdit))
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).clip(RoundedCornerShape(30.dp)).background(Color(0xEB1C1C1E))
            .heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (row in tiles.chunked(4)) {
            Row(Modifier.fillMaxWidth()) {
                for (tile in row) TileButton(tile, chosen == tile.name && tile.options != null, Modifier.weight(1f)) {
                    if (tile.options != null) chosen = if (chosen == tile.name) null else tile.name else tile.tap()
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            // The choices open right below the row they belong to.
            val open = row.firstOrNull { it.name == chosen && it.options != null }
            AnimatedContent(
                open?.name, Modifier.fillMaxWidth(), contentAlignment = Alignment.Center, label = "options",
                transitionSpec = { fadeIn(tween(200, 60)) togetherWith fadeOut(tween(90)) using SizeTransform(clip = true) { _, _ -> spring(0.9f, 500f) } },
            ) { name ->
                val options = tiles.firstOrNull { it.name == name }?.options
                if (options != null) Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), contentAlignment = Alignment.Center) { options() }
                else Spacer(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun TileButton(tile: Tile, open: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val haptics = LocalHaptics.current
    val source = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (open) Ink.Text else if (tile.active) Ink.Accent.copy(alpha = 0.22f) else Color(0x1FFFFFFF), tween(180), label = "tile")
    val ink by animateColorAsState(if (open) Ink.Black else if (tile.active) Ink.Accent else Ink.Text, tween(180), label = "ink")
    Column(
        modifier.press(source, 0.92f).clickable(source, null, role = Role.Button) { haptics?.tap(); onTap() }.semantics { if (tile.value.isNotEmpty()) stateDescription = tile.value }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) { Glyph(tile.icon, tint = ink) }
        Txt(tile.name, Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp), size = 11.sp, weight = FontWeight.Medium, lines = 1, align = TextAlign.Center)
        if (tile.value.isNotEmpty()) Txt(tile.value, size = 11.sp, color = if (tile.active) Ink.Accent else Ink.Muted, lines = 1, align = TextAlign.Center)
    }
}
