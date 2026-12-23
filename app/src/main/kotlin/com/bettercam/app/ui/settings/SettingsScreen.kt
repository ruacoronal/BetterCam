package com.bettercam.app.ui.settings

import android.content.Intent
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bettercam.app.BuildConfig
import com.bettercam.app.R
import com.bettercam.app.app
import com.bettercam.app.camera.CameraViewModel
import com.bettercam.app.data.AntiBanding
import com.bettercam.app.data.AppSettings
import com.bettercam.app.data.GridStyle
import com.bettercam.app.data.HdrSetting
import com.bettercam.app.data.Languages
import com.bettercam.app.data.Metering
import com.bettercam.app.data.PeakingColour
import com.bettercam.app.data.PhotoAspect
import com.bettercam.app.data.PhotoFormat
import com.bettercam.app.data.Processing
import com.bettercam.app.data.VideoBitrate
import com.bettercam.app.data.VolumeKey
import com.bettercam.app.ui.camera.bracketLabel
import com.bettercam.app.ui.camera.gridName
import com.bettercam.app.ui.camera.label
import com.bettercam.app.ui.camera.meteringName
import com.bettercam.app.ui.camera.processingName
import com.bettercam.app.ui.camera.seconds
import com.bettercam.app.ui.gallery.ConfirmDialog
import com.bettercam.app.ui.kit.Choices
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.PercentRuler
import com.bettercam.app.ui.kit.PillButton
import com.bettercam.app.ui.kit.Switch
import com.bettercam.app.ui.kit.Txt
import com.bettercam.app.ui.kit.press
import com.bettercam.app.ui.kit.switchRow
import com.bettercam.app.update.UpdateProblem
import com.bettercam.app.update.UpdateState
import com.bettercam.app.update.Updater
import com.bettercam.imaging.Look
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private enum class Page(val title: Int, val icon: ImageVector, val tint: Color, val depth: Int = 1) {
    HOME(R.string.settings, Icons.Settings, Color.Gray, 0),
    ENGINE(R.string.processing, Icons.Chip, Color(0xFFFF9F0A)),
    PHOTO(R.string.mode_photo, Icons.Camera, Color(0xFF636366)),
    VIDEO(R.string.mode_video, Icons.Video, Color(0xFFFF453A)),
    VIEWFINDER(R.string.viewfinder, Icons.Grid, Color(0xFF0A84FF)),
    ADVANCED(R.string.advanced, Icons.Meter, Color(0xFF30B0C7)),
    CONTROLS(R.string.controls, Icons.Sliders, Color(0xFF5E5CE6)),
    LOOKS(R.string.my_looks, Icons.Looks, Color(0xFFFF375F)),
    LANGUAGE(R.string.language, Icons.Globe, Color(0xFF32ADE6)),
    ABOUT(R.string.about, Icons.Info, Color(0xFF636366)),
    LICENCES(R.string.licences, Icons.Info, Color.Gray, 2),
}

@Composable
fun SettingsScreen(vm: CameraViewModel, onGallery: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val s by vm.settings.collectAsStateWithLifecycle()
    val caps by vm.engine.caps.collectAsStateWithLifecycle()
    val custom by context.app.looks.customLooks.collectAsStateWithLifecycle()
    var resetting by remember { mutableStateOf(false) }
    var doomed by remember { mutableStateOf<Look?>(null) }
    var exporting by remember { mutableStateOf<Look?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    fun up() { if (page == Page.HOME) onBack() else page = if (page == Page.LICENCES) Page.ABOUT else Page.HOME }
    fun set(change: (AppSettings) -> AppSettings) = vm.update(change)

    // A waiting update comes first. Decided once, so nothing jumps while the page is open.
    val updateFirst = rememberSaveable { context.app.updater.state.value is UpdateState.Available }
    val updates = @Composable {
        Group(R.string.updates) {
            Updates(context.app.updater)
            Flag(R.string.update_auto, s.autoUpdate, R.string.update_auto_note) { v -> set { it.copy(autoUpdate = v) } }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            problem = null
            runCatching { context.app.looks.import(context.contentResolver, uri) }.onFailure { problem = R.string.lut_bad }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val look = exporting
        exporting = null
        if (uri != null && look != null) scope.launch {
            problem = null
            runCatching { context.app.looks.export(look, context.contentResolver, uri) }.onFailure { problem = R.string.msg_save_failed }
        }
    }

    BackHandler(onBack = ::up)
    Box(Modifier.fillMaxSize().background(Ink.Black)) {
        AnimatedContent(
            page, label = "page",
            transitionSpec = {
                val way = if (targetState.depth >= initialState.depth) 1 else -1
                val glide = spring<IntOffset>(0.95f, 420f)
                (slideInHorizontally(glide) { it * way } + fadeIn(tween(200))) togetherWith (slideOutHorizontally(glide) { -it / 3 * way } + fadeOut(tween(200)))
            },
        ) { now ->
            Column(Modifier.fillMaxSize().background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Icons.Back, stringResource(R.string.back), ::up)
                    Txt(stringResource(now.title), Modifier.padding(start = 4.dp).semantics { heading() }, size = 20.sp, weight = FontWeight.SemiBold)
                }
                val auto = stringResource(R.string.auto)
                val on = stringResource(R.string.on)
                val off = stringResource(R.string.off)
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    when (now) {
                        Page.HOME -> {
                            if (updateFirst) updates()
                            Group {
                                Entry(Page.ENGINE, processingName(s.processing)) { page = it }
                                Entry(Page.PHOTO, s.format.label) { page = it }
                                Entry(Page.VIDEO, "${caps.videoSize(s.videoSize).label} · ${caps.videoFps(s.videoFps)}") { page = it }
                            }
                            Group {
                                Entry(Page.VIEWFINDER) { page = it }
                                Entry(Page.ADVANCED) { page = it }
                                Entry(Page.CONTROLS) { page = it }
                            }
                            Group {
                                Entry(Page.LOOKS, custom.size.takeIf { it > 0 }?.toString().orEmpty()) { page = it }
                                Action(R.string.edit_photos, Icons.Wand, Color(0xFFBF5AF2)) { onGallery() }
                            }
                            Group {
                                Entry(Page.LANGUAGE, Languages.NAMES[Languages.current(context)] ?: auto) { page = it }
                                Entry(Page.ABOUT, BuildConfig.VERSION_NAME) { page = it }
                            }
                            if (Updater.AVAILABLE && !updateFirst) updates()
                        }
                        Page.ENGINE -> {
                            Group {
                                Pick(R.string.processing, Processing.entries, s.processing, { processingName(it) }, R.string.processing_note) { v -> set { it.copy(processing = v) } }
                                if (!caps.plainPictures) Txt(stringResource(R.string.processing_limited), Modifier.padding(bottom = 12.dp), size = 13.sp, color = Ink.Accent)
                                if (caps.raw && s.processing == Processing.NATURAL) Flag(R.string.from_raw, s.fromRaw, R.string.from_raw_note) { v -> set { it.copy(fromRaw = v) } }
                            }
                            Group {
                                Slide(R.string.p_sharpness, s.sharpness, 0f..1f) { v -> set { it.copy(sharpness = v) } }
                                Slide(R.string.p_noise, s.denoise, 0f..1f) { v -> set { it.copy(denoise = v) } }
                                Txt(stringResource(R.string.own_detail_note), Modifier.padding(bottom = 12.dp), size = 13.sp, color = Ink.Muted)
                            }
                            Group {
                                Slide(R.string.p_contrast, s.contrast, -1f..1f) { v -> set { it.copy(contrast = v) } }
                                Slide(R.string.p_saturation, s.saturation, -1f..1f) { v -> set { it.copy(saturation = v) } }
                            }
                            Group { Flag(R.string.save_original, s.saveOriginal, R.string.save_original_note) { v -> set { it.copy(saveOriginal = v) } } }
                        }
                        Page.PHOTO -> Group {
                            Pick(R.string.format, PhotoFormat.entries, s.format, { it.label }, R.string.format_note,
                                { it == PhotoFormat.JPEG || (it == PhotoFormat.RAW_JPEG && caps.raw) || (it == PhotoFormat.ULTRA_HDR && caps.ultraHdr) }) { v -> set { it.copy(format = v) } }
                            val names = mapOf(88 to stringResource(R.string.quality_small), 96 to stringResource(R.string.quality_high), 100 to stringResource(R.string.quality_max))
                            Pick(R.string.quality, listOf(88, 96, 100), s.jpegQuality, { names.getValue(it) }) { v -> set { it.copy(jpegQuality = v) } }
                            Pick(R.string.aspect, PhotoAspect.entries, s.aspect, { it.label }) { v -> set { it.copy(aspect = v) } }
                            Pick(R.string.hdr, HdrSetting.entries, s.hdr, { when (it) { HdrSetting.AUTO -> auto; HdrSetting.ON -> on; HdrSetting.OFF -> off } }, R.string.hdr_note) { v -> set { it.copy(hdr = v) } }
                            Pick(R.string.interval, listOf(0, 2, 5, 10, 30, 60), s.interval, { if (it == 0) off else seconds(it) }, R.string.interval_note) { v -> set { it.copy(interval = v) } }
                            Pick(R.string.bracket, listOf(0f, 1f, 2f, 3f), s.bracket, { if (it == 0f) off else bracketLabel(it) }, R.string.bracket_note) { v -> set { it.copy(bracket = v) } }
                            Flag(R.string.mirror_selfies, s.mirrorSelfies, R.string.mirror_note) { v -> set { it.copy(mirrorSelfies = v) } }
                            Flag(R.string.scan_codes, s.scanCodes, R.string.scan_note) { v -> set { it.copy(scanCodes = v) } }
                        }
                        Page.VIDEO -> Group {
                            Pick(R.string.resolution, caps.videoSizes, caps.videoSize(s.videoSize), { it.label }) { v -> set { it.copy(videoSize = v) } }
                            Pick(R.string.frame_rate, caps.videoFps, caps.videoFps(s.videoFps), { "$it" }) { v -> set { it.copy(videoFps = v) } }
                            val rates = mapOf(VideoBitrate.STANDARD to stringResource(R.string.standard), VideoBitrate.HIGH to stringResource(R.string.quality_high), VideoBitrate.MAX to stringResource(R.string.quality_max))
                            Pick(R.string.bitrate, VideoBitrate.entries, s.videoBitrate, { rates.getValue(it) }, R.string.bitrate_note) { v -> set { it.copy(videoBitrate = v) } }
                            if (caps.stabilization) Flag(R.string.stabilization, s.stabilize) { v -> set { it.copy(stabilize = v) } }
                            Flag(R.string.microphone, s.microphone) { v -> set { it.copy(microphone = v) } }
                            Pick(R.string.timelapse_speed, listOf(5, 15, 30, 60, 120), s.timelapse, { "$it×" }) { v -> set { it.copy(timelapse = v) } }
                        }
                        Page.VIEWFINDER -> {
                            Group {
                                Pick(R.string.grid, GridStyle.entries, s.grid, { gridName(it) }) { v -> set { it.copy(grid = v) } }
                                if (vm.motion.available) Flag(R.string.level, s.level) { v -> set { it.copy(level = v) } }
                            }
                            Group {
                                Flag(R.string.histogram, s.histogram, R.string.histogram_note) { v -> set { it.copy(histogram = v) } }
                                Flag(R.string.false_colour, s.falseColour, R.string.false_colour_note) { v -> set { it.copy(falseColour = v) } }
                                Flag(R.string.zebra, s.zebra, R.string.zebra_note) { v -> set { it.copy(zebra = v) } }
                                if (s.zebra) Pick(R.string.zebra_level, listOf(70, 80, 90, 95, 97, 100), s.zebraLevel, { "$it" }) { v -> set { it.copy(zebraLevel = v) } }
                                Flag(R.string.peaking, s.peaking, R.string.peaking_note) { v -> set { it.copy(peaking = v) } }
                                val colours = mapOf(PeakingColour.RED to stringResource(R.string.c_red), PeakingColour.YELLOW to stringResource(R.string.c_yellow), PeakingColour.GREEN to stringResource(R.string.c_green), PeakingColour.BLUE to stringResource(R.string.c_blue), PeakingColour.WHITE to stringResource(R.string.c_white))
                                if (s.peaking) Pick(R.string.peaking_colour, PeakingColour.entries, s.peakingColour, { colours.getValue(it) }) { v -> set { it.copy(peakingColour = v) } }
                            }
                        }
                        Page.ADVANCED -> Group {
                            if (caps.meteringAreas) Pick(R.string.metering, Metering.entries, s.metering, { meteringName(it) }) { v -> set { it.copy(metering = v) } }
                            Pick(R.string.anti_banding, AntiBanding.entries, s.antiBanding, { when (it) { AntiBanding.AUTO -> auto; AntiBanding.HZ50 -> "50 Hz"; AntiBanding.HZ60 -> "60 Hz"; AntiBanding.OFF -> off } }, R.string.anti_banding_note) { v -> set { it.copy(antiBanding = v) } }
                            if (caps.opticalStabilizer) Flag(R.string.optical, s.opticalStabilizer, R.string.optical_note) { v -> set { it.copy(opticalStabilizer = v) } }
                        }
                        Page.CONTROLS -> Group {
                            val names = mapOf(VolumeKey.SHUTTER to stringResource(R.string.volume_shutter), VolumeKey.ZOOM to stringResource(R.string.volume_zoom), VolumeKey.SYSTEM to stringResource(R.string.volume_system))
                            Pick(R.string.volume_keys, VolumeKey.entries, s.volumeKey, { names.getValue(it) }) { v -> set { it.copy(volumeKey = v) } }
                            Flag(R.string.shutter_sound, s.shutterSound) { v -> set { it.copy(shutterSound = v) } }
                            Flag(R.string.haptics, s.haptics) { v -> set { it.copy(haptics = v) } }
                            Flag(R.string.keep_mode, s.keepMode, R.string.keep_mode_note) { v -> set { it.copy(keepMode = v) } }
                            Flag(R.string.keep_look, s.keepLook, R.string.keep_look_note) { v -> set { it.copy(keepLook = v) } }
                        }
                        Page.LOOKS -> Group {
                            if (custom.isEmpty()) Txt(stringResource(R.string.my_looks_empty), Modifier.padding(vertical = 14.dp), size = 14.sp, color = Ink.Muted)
                            for (look in custom) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                                Txt(look.name, Modifier.weight(1f), lines = 1)
                                IconButton(Icons.Share, stringResource(R.string.export_look, look.name), { exporting = look; exporter.launch("${look.name}.cube") })
                                IconButton(Icons.Trash, stringResource(R.string.delete_look, look.name), { doomed = look })
                            }
                            Action(R.string.import_lut, Icons.Import) { importer.launch(arrayOf("*/*")) }
                            problem?.let { Txt(stringResource(it), Modifier.padding(bottom = 14.dp), size = 14.sp, color = Ink.Record) }
                        }
                        Page.LANGUAGE -> Group {
                            for (tag in listOf(Languages.AUTO) + Languages.NAMES.keys) Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(tag == Languages.current(context), null, null, role = Role.RadioButton) { activity?.let { Languages.choose(it, tag) } },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt(Languages.NAMES[tag] ?: auto, Modifier.weight(1f))
                                if (tag == Languages.current(context)) Glyph(Icons.Check, tint = Ink.Accent, size = 20.dp)
                            }
                        }
                        Page.ABOUT -> Group {
                            Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Txt(stringResource(R.string.privacy), weight = FontWeight.Medium)
                                Txt(stringResource(if (Updater.AVAILABLE) R.string.privacy_body_ota else R.string.privacy_body), size = 14.sp, color = Ink.Muted)
                            }
                            Action(R.string.licences) { page = Page.LICENCES }
                            Action(R.string.reset_all) { resetting = true }
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                                Txt(stringResource(R.string.version), Modifier.weight(1f))
                                Txt(BuildConfig.VERSION_NAME, color = Ink.Muted, tabular = true)
                            }
                        }
                        Page.LICENCES -> Licences()
                    }
                }
            }
        }
        if (resetting) ConfirmDialog(stringResource(R.string.reset_all), stringResource(R.string.reset_all_body), stringResource(R.string.reset), {
            resetting = false
            set { AppSettings(introSeen = true) }
        }) { resetting = false }
        doomed?.let { look ->
            ConfirmDialog(stringResource(R.string.delete_look, look.name), stringResource(R.string.delete_look_body), stringResource(R.string.delete), {
                doomed = null
                if (s.lookId == look.id) set { it.copy(lookId = "original", lookIntensity = 1f) }
                context.app.looks.delete(look)
            }) { doomed = null }
        }
    }
}

@Composable
private fun Updates(updater: Updater) {
    val context = LocalContext.current
    val state by updater.state.collectAsStateWithLifecycle()
    var allow by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { if (updater.canInstall) allow = false; onPauseOrDispose {} }
    val now = state
    val offer = now as? UpdateState.Available ?: (now as? UpdateState.Failed)?.retry
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (now) {
            UpdateState.Idle -> Unit
            UpdateState.Checking -> Txt(stringResource(R.string.update_checking), color = Ink.Muted)
            UpdateState.Latest -> Txt(stringResource(R.string.update_latest), color = Ink.Muted)
            is UpdateState.Available -> {
                Txt(stringResource(R.string.update_available, now.release.version, Formatter.formatShortFileSize(context, now.apk.size)), weight = FontWeight.Medium)
                now.release.body?.trim()?.takeIf { it.isNotEmpty() }?.let { Txt(it, size = 14.sp, color = Ink.Muted, lines = 12) }
            }
            is UpdateState.Downloading -> Txt(stringResource(R.string.update_downloading, (now.progress * 100).toInt()), tabular = true)
            is UpdateState.Installing -> Txt(stringResource(R.string.update_installing))
            is UpdateState.Failed -> Txt(
                stringResource(when (now.problem) { UpdateProblem.OFFLINE -> R.string.update_offline; UpdateProblem.BAD_FILE -> R.string.update_bad; UpdateProblem.INSTALL -> R.string.update_install_failed }),
                size = 14.sp, color = Ink.Record,
            )
        }
        if (allow) Txt(stringResource(R.string.update_allow), size = 14.sp, color = Ink.Accent)
        val busy = now is UpdateState.Checking || now is UpdateState.Downloading || now is UpdateState.Installing
        if (offer != null) PillButton(stringResource(R.string.update_install), {
            if (updater.canInstall) updater.install(offer) else {
                allow = true
                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())) }
            }
        }, primary = true)
        else PillButton(stringResource(R.string.update_check), { updater.check() }, enabled = !busy)
    }
}

@Composable
private fun Group(title: Int? = null, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (title != null) Txt(stringResource(title), Modifier.padding(start = 16.dp).semantics { heading() }, size = 13.sp, color = Ink.Muted, weight = FontWeight.Medium)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ink.Surface).padding(horizontal = 16.dp, vertical = 4.dp), content = content)
}

@Composable
private fun Flag(title: Int, on: Boolean, note: Int? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().switchRow(on, onChange = onChange).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Txt(stringResource(title))
            if (note != null) Txt(stringResource(note), size = 13.sp, color = Ink.Muted)
        }
        Switch(on)
    }
}

/** The choices get their own line, so long words in any language still fit. */
@Composable
private fun <T> Pick(title: Int, options: List<T>, value: T, label: @Composable (T) -> String, note: Int? = null, enabled: (T) -> Boolean = { true }, onPick: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Txt(stringResource(title))
        if (note != null) Txt(stringResource(note), size = 13.sp, color = Ink.Muted)
        Choices(options, value, label, onPick, enabled = enabled)
    }
}

@Composable
private fun Slide(title: Int, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    Row { Txt(stringResource(title), Modifier.weight(1f)); Txt("${(value * 100).roundToInt()}", color = if (value != 0f) Ink.Accent else Ink.Muted, tabular = true) }
    PercentRuler(value, range, onChange, stringResource(title))
}

/** A white symbol on its own colour, so a page is found by eye before its name is read. */
@Composable
private fun Badge(icon: ImageVector, tint: Color) = Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint), contentAlignment = Alignment.Center) { Glyph(icon, tint = Color.White, size = 19.dp) }

@Composable
private fun Entry(page: Page, value: String = "", onOpen: (Page) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val haptics = LocalHaptics.current
    Row(
        Modifier.fillMaxWidth().press(source, 0.98f).heightIn(min = 54.dp).clickable(source, null, role = Role.Button) { haptics?.tap(); onOpen(page) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Badge(page.icon, page.tint)
        Txt(stringResource(page.title), Modifier.weight(1f))
        if (value.isNotEmpty()) Txt(value, color = Ink.Muted, lines = 1)
        Glyph(Icons.Forward, tint = Ink.Faint, size = 18.dp)
    }
}

@Composable
private fun Action(title: Int, icon: ImageVector = Icons.Forward, badge: Color? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(null, null, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (badge != null) Badge(icon, badge)
        Txt(stringResource(title), Modifier.weight(1f))
        Glyph(if (badge != null) Icons.Forward else icon, tint = Ink.Faint, size = 18.dp)
    }
}

private val LIBRARIES = listOf(
    "AndroidX, CameraX, Jetpack Compose, Media3" to "Copyright The Android Open Source Project\nApache License 2.0",
    "Kotlin, kotlinx.coroutines, kotlinx.serialization" to "Copyright JetBrains s.r.o. and contributors\nApache License 2.0",
    "ZXing" to "Copyright ZXing authors\nApache License 2.0",
    "ML Kit Selfie Segmentation" to "Copyright Google LLC\nML Kit Terms of Service",
)

@Composable
private fun Licences() = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    for ((name, text) in LIBRARIES) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ink.Surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Txt(name, weight = FontWeight.Medium)
        Txt(text, size = 13.sp, color = Ink.Muted)
    }
}
