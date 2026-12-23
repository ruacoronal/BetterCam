package com.bettercam.app.ui.camera

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bettercam.app.R
import com.bettercam.app.app
import com.bettercam.app.camera.CameraCaps
import com.bettercam.app.camera.CameraMessage
import com.bettercam.app.camera.CameraViewModel
import com.bettercam.app.data.CameraMode
import com.bettercam.app.data.FlashSetting
import com.bettercam.app.data.PhotoFormat
import com.bettercam.app.data.Processing
import com.bettercam.app.ui.kit.Chip
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.Txt
import com.bettercam.app.ui.kit.press
import com.bettercam.app.update.UpdateState
import kotlinx.coroutines.delay

/** What the strip between viewfinder and shutter was asked to show. */
private enum class Tray { NONE, LOOKS, QUICK }
private enum class Panel { NONE, LOOKS, QUICK, PRO, APERTURE }

@Composable
fun CameraScreen(vm: CameraViewModel, visible: Boolean, onGallery: () -> Unit, onEdit: () -> Unit, onSettings: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val recording by vm.engine.recordingState.collectAsStateWithLifecycle()
    val caps by vm.engine.caps.collectAsStateWithLifecycle()
    var tray by rememberSaveable { mutableStateOf(Tray.NONE) }
    val turn = iconRotation(vm)
    val message = messageText(vm)

    LaunchedEffect(tray, visible) { vm.setLooksOpen(tray == Tray.LOOKS && visible) }
    LaunchedEffect(settings.mode) { if (tray == Tray.QUICK) tray = Tray.NONE }
    BackHandler(visible && tray != Tray.NONE) { tray = Tray.NONE }

    val panel = when {
        recording != null -> Panel.NONE
        tray == Tray.LOOKS -> Panel.LOOKS
        tray == Tray.QUICK -> Panel.QUICK
        settings.mode == CameraMode.PRO -> Panel.PRO
        settings.mode == CameraMode.PORTRAIT -> Panel.APERTURE
        else -> Panel.NONE
    }
    val top: @Composable (Modifier, Boolean) -> Unit = { m, narrow ->
        TopBar(vm, caps, turn, tray == Tray.QUICK, recording != null, narrow, { tray = if (tray == Tray.QUICK) Tray.NONE else Tray.QUICK }, onSettings, m)
    }
    val panels: @Composable (Dp) -> Unit = { room ->
        AnimatedContent(
            panel, Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter, label = "panel",
            transitionSpec = {
                (fadeIn(tween(220, 60)) + slideInVertically(spring(0.86f, 380f)) { it / 4 }) togetherWith (fadeOut(tween(120)) + slideOutVertically(tween(180)) { it / 6 }) using
                    SizeTransform(clip = false) { _, _ -> spring(0.88f, 380f) }
            },
        ) { now ->
            when (now) {
                Panel.NONE -> Spacer(Modifier.fillMaxWidth())
                Panel.LOOKS -> LooksTray(vm)
                Panel.QUICK -> QuickPanel(vm, caps, room, onEdit)
                Panel.PRO -> ProPanel(vm, caps)
                Panel.APERTURE -> AperturePanel(vm)
            }
        }
    }
    // Part of the same column as the panels, so nothing can ever slide over the zoom buttons.
    val floating: @Composable (Dp) -> Unit = { gap ->
        Column(Modifier.padding(bottom = gap), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (panel != Panel.QUICK) Hints(vm)
            if (caps.zoomStops.size > 1 || caps.maxZoom > 1f) ZoomControl(vm)
        }
    }
    val shutter: @Composable (Boolean) -> Unit = { vertical ->
        ShutterRow(vm, turn, vertical, tray == Tray.LOOKS, { tray = if (tray == Tray.LOOKS) Tray.NONE else Tray.LOOKS }, onGallery, onEdit)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val ratio = if (settings.mode.isVideo) 16f / 9f else settings.aspect.ratio
        val room = maxHeight
        val width = maxWidth
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Viewfinder(vm, visible, Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = true))
                Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    floating(10.dp)
                    Box(Modifier.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Color(0x99000000))) { panels(room * 0.6f) }
                }
                Message(message, Modifier.align(Alignment.TopCenter).padding(top = 16.dp))
            }
            Column(Modifier.width(140.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                top(Modifier.fillMaxWidth(), true)
                ModeList(vm, Modifier.weight(1f))
                shutter(true)
            }
        } else Box(Modifier.fillMaxSize()) {
            // Tall frames run underneath the controls; shorter ones sit right below the top bar.
            val frame = width * ratio
            val free = room - TOP
            val clear = free - CONTROLS
            Box(Modifier.fillMaxWidth().padding(top = TOP).height(if (frame < clear) clear else minOf(frame, free)), contentAlignment = Alignment.Center) {
                Viewfinder(vm, visible, if (frame <= free) Modifier.fillMaxWidth().aspectRatio(1f / ratio) else Modifier.fillMaxHeight().aspectRatio(1f / ratio, true))
            }
            top(Modifier.fillMaxWidth().align(Alignment.TopCenter), false)
            Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                // Short pictures end above the controls: the buttons then sit inside the picture, not on its edge.
                val gap by animateDpAsState(if (panel == Panel.NONE && frame < clear) (clear - frame) / 2 + 12.dp else 10.dp, spring(0.88f, 380f), label = "gap")
                floating(gap)
                val shade by animateFloatAsState(if (frame > clear || panel != Panel.NONE) 0.62f else 0f, tween(260), label = "shade")
                // A panel stands on its own sheet; the bare controls only need the picture to darken towards them.
                val sheet by animateFloatAsState(if (panel != Panel.NONE) 1f else 0f, tween(260), label = "sheet")
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp * sheet, topEnd = 28.dp * sheet))
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = shade * sheet), Color.Black.copy(alpha = shade)))),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    panels(room - TOP - CONTROLS - 76.dp)
                    AnimatedVisibility(recording == null) { ModeCarousel(vm) }
                    shutter(false)
                }
            }
            Message(message, Modifier.align(Alignment.TopCenter).padding(top = TOP + 16.dp))
        }
    }
}

private val TOP = 52.dp

/** Mode names plus the shutter row. */
private val CONTROLS = 168.dp

@Composable
private fun Message(text: String?, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    AnimatedVisibility(text != null, modifier, enter = fadeIn() + slideInVertically(spring(0.7f, 500f)) { -it }, exit = fadeOut() + slideOutVertically { -it / 2 }) { Chip(last) }
}

/** Icons turn with the phone while the layout stays put, taking the short way round. */
@Composable
private fun iconRotation(vm: CameraViewModel): Float {
    val attitude by vm.motion.attitude.collectAsStateWithLifecycle()
    val display = LocalContext.current.display()
    val wanted = attitude.quarter * 90 - display * 90
    var target by remember { mutableIntStateOf(0) }
    LaunchedEffect(wanted) {
        var delta = ((wanted - target) % 360 + 360) % 360
        if (delta > 180) delta -= 360
        target += delta
    }
    return animateFloatAsState(target.toFloat(), spring(dampingRatio = 0.8f, stiffness = 260f), label = "turn").value
}

@Suppress("DEPRECATION")
private fun android.content.Context.display(): Int =
    getSystemService(android.view.WindowManager::class.java).defaultDisplay.rotation

@Composable
private fun messageText(vm: CameraViewModel): String? {
    var current by remember { mutableStateOf<CameraMessage?>(null) }
    LaunchedEffect(vm) {
        vm.messages.collect {
            current = it
            delay(2600)
            current = null
        }
    }
    return when (current) {
        null -> null
        CameraMessage.CAPTURE_FAILED -> stringResource(R.string.msg_capture_failed)
        CameraMessage.SAVE_FAILED -> stringResource(R.string.msg_save_failed)
        CameraMessage.NO_PERSON -> stringResource(R.string.portrait_hint)
        CameraMessage.RECORDING_FAILED -> stringResource(R.string.msg_recording_failed)
    }
}

@Composable
private fun TopBar(vm: CameraViewModel, caps: CameraCaps, turn: Float, open: Boolean, recording: Boolean, narrow: Boolean, onQuick: () -> Unit, onSettings: () -> Unit, modifier: Modifier) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val flash = @Composable {
        val (icon, label) = when (settings.flash) {
            FlashSetting.AUTO -> Icons.FlashAuto to stringResource(R.string.flash_auto)
            FlashSetting.ON -> Icons.FlashOn to stringResource(R.string.flash_on)
            FlashSetting.OFF -> Icons.FlashOff to stringResource(R.string.flash_off)
            FlashSetting.TORCH -> Icons.Torch to stringResource(R.string.flash_torch)
        }
        IconButton(icon, label, {
            vm.update { s ->
                s.copy(flash = if (s.mode.isVideo) { if (s.flash == FlashSetting.TORCH) FlashSetting.OFF else FlashSetting.TORCH }
                else when (s.flash) { FlashSetting.AUTO -> FlashSetting.ON; FlashSetting.ON -> FlashSetting.OFF; else -> FlashSetting.AUTO })
            }
        }, active = settings.flash == FlashSetting.ON || settings.flash == FlashSetting.TORCH, enabled = (caps.hasFlash || settings.front) && settings.mode != CameraMode.NIGHT, rotation = turn)
    }
    val gear = @Composable {
        val update by LocalContext.current.app.updater.state.collectAsStateWithLifecycle()
        val waiting = update is UpdateState.Available
        Box {
            IconButton(Icons.Settings, stringResource(R.string.settings) + if (waiting) ", " + stringResource(R.string.updates) else "", onSettings, rotation = turn)
            if (waiting) Box(Modifier.align(Alignment.TopEnd).padding(9.dp).size(9.dp).clip(CircleShape).background(Ink.Accent))
        }
    }
    if (narrow) Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row { flash(); if (!recording) gear() }
        if (!recording) StatusPill(vm, caps, open, onQuick)
    } else Box(modifier.height(TOP).padding(horizontal = 6.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) { flash() }
        AnimatedVisibility(!recording, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) { StatusPill(vm, caps, open, onQuick) }
        AnimatedVisibility(!recording, Modifier.align(Alignment.CenterEnd), enter = fadeIn(), exit = fadeOut()) { gear() }
    }
}

/** Says in a few characters what the next shot will be, and opens everything that can change it. */
@Composable
private fun StatusPill(vm: CameraViewModel, caps: CameraCaps, open: Boolean, onClick: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    val source = remember { MutableInteractionSource() }
    val text = when {
        s.mode == CameraMode.TIMELAPSE -> "${caps.videoSize(s.videoSize).label} · ${s.timelapse}×"
        s.mode == CameraMode.VIDEO -> "${caps.videoSize(s.videoSize).label} · ${caps.videoFps(s.videoFps)}"
        else -> listOfNotNull(
            when {
                s.format == PhotoFormat.ULTRA_HDR && caps.ultraHdr && (s.mode == CameraMode.PHOTO || s.mode == CameraMode.PRO) -> "HDR+"
                s.mode == CameraMode.NIGHT -> null
                s.format == PhotoFormat.RAW_JPEG && caps.raw && s.mode == CameraMode.PRO -> "RAW"
                s.processing == Processing.NATURAL -> stringResource(R.string.processing_natural)
                else -> "JPEG"
            },
            s.aspect.label, s.timerSeconds.takeIf { it > 0 }?.let(::seconds), s.interval.takeIf { it > 0 }?.let { "↻ ${seconds(it)}" },
        ).joinToString(" · ")
    }
    val flip by animateFloatAsState(if (open) 180f else 0f, spring(0.65f, 380f), label = "chevron")
    val label = stringResource(R.string.quick_settings)
    Row(
        Modifier.height(48.dp).press(source, 0.94f).clickable(source, null, role = Role.Button) { haptics?.tap(); onClick() }.semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.height(32.dp).clip(CircleShape).background(if (open) Ink.Accent.copy(alpha = 0.2f) else Color(0x24FFFFFF)).padding(start = 14.dp, end = 8.dp).animateContentSize(spring(0.85f, 500f)),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Txt(text, size = 13.sp, weight = FontWeight.SemiBold, tabular = true, lines = 1, color = if (open) Ink.Accent else Ink.Text)
            Glyph(Icons.ChevronDown, Modifier.rotate(flip), if (open) Ink.Accent else Ink.Muted, 18.dp)
        }
    }
}
