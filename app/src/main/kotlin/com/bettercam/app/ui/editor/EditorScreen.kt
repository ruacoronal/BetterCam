package com.bettercam.app.ui.editor

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bettercam.app.R
import com.bettercam.app.app
import com.bettercam.app.ui.camera.APERTURES
import com.bettercam.app.ui.camera.FrameStrip
import com.bettercam.app.ui.camera.HistogramView
import com.bettercam.app.ui.camera.LookStrip
import com.bettercam.app.ui.gallery.ConfirmDialog
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.PercentRuler
import com.bettercam.app.ui.kit.PillButton
import com.bettercam.app.ui.kit.Ruler
import com.bettercam.app.ui.kit.Switch
import com.bettercam.app.ui.kit.Txt
import com.bettercam.app.ui.kit.switchRow
import com.bettercam.imaging.ColorRecipe
import com.bettercam.imaging.DetailRecipe
import com.bettercam.imaging.EditRecipe
import com.bettercam.imaging.LookCategory
import com.bettercam.imaging.Looks
import com.bettercam.imaging.PortraitRecipe
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Tool(val icon: ImageVector, @StringRes val label: Int) {
    LOOKS(Icons.Looks, R.string.looks), LIGHT(Icons.Sun, R.string.tool_light), COLOUR(Icons.Palette, R.string.tool_colour),
    DETAIL(Icons.Detail, R.string.tool_detail), CROP(Icons.Crop, R.string.tool_crop), CURVES(Icons.Curve, R.string.tool_curves),
    MIXER(Icons.Sliders, R.string.tool_mixer), GRADE(Icons.Aperture, R.string.tool_grade), PORTRAIT(Icons.Person, R.string.mode_portrait), FRAME(Icons.Frame, R.string.frames),
}

/** One slider: where its value lives in the recipe, and how far it goes. */
internal class Param(@StringRes val label: Int, val range: ClosedFloatingPointRange<Float>, val get: (EditRecipe) -> Float, val set: (EditRecipe, Float) -> EditRecipe)

private val BOTH = -1f..1f
private val UP = 0f..1f
private fun color(@StringRes l: Int, r: ClosedFloatingPointRange<Float> = BOTH, g: (ColorRecipe) -> Float, s: (ColorRecipe, Float) -> ColorRecipe) =
    Param(l, r, { g(it.color) }, { e, v -> e.copy(color = s(e.color, v)) })
private fun detail(@StringRes l: Int, r: ClosedFloatingPointRange<Float> = BOTH, g: (DetailRecipe) -> Float, s: (DetailRecipe, Float) -> DetailRecipe) =
    Param(l, r, { g(it.detail) }, { e, v -> e.copy(detail = s(e.detail, v)) })

private val LIGHT = listOf(
    color(R.string.p_exposure, -2f..2f, { it.exposure }) { c, v -> c.copy(exposure = v) },
    detail(R.string.p_brilliance, g = { it.brilliance }) { d, v -> d.copy(brilliance = v) },
    detail(R.string.p_highlights, g = { it.highlights }) { d, v -> d.copy(highlights = v) },
    detail(R.string.p_shadows, g = { it.shadows }) { d, v -> d.copy(shadows = v) },
    color(R.string.p_contrast, g = { it.contrast }) { c, v -> c.copy(contrast = v) },
    color(R.string.p_brightness, g = { it.brightness }) { c, v -> c.copy(brightness = v) },
    color(R.string.p_blacks, g = { it.blackPoint }) { c, v -> c.copy(blackPoint = v) },
    color(R.string.p_whites, g = { it.whitePoint }) { c, v -> c.copy(whitePoint = v) },
    color(R.string.p_fade, UP, { it.fade }) { c, v -> c.copy(fade = v) },
)
private val COLOUR = listOf(
    color(R.string.p_saturation, g = { it.saturation }) { c, v -> c.copy(saturation = v) },
    color(R.string.p_vibrance, g = { it.vibrance }) { c, v -> c.copy(vibrance = v) },
    color(R.string.p_warmth, g = { it.warmth }) { c, v -> c.copy(warmth = v) },
    color(R.string.tint, g = { it.tint }) { c, v -> c.copy(tint = v) },
)
private val DETAIL = listOf(
    detail(R.string.p_sharpness, UP, { it.sharpness }) { d, v -> d.copy(sharpness = v) },
    detail(R.string.p_clarity, g = { it.clarity }) { d, v -> d.copy(clarity = v) },
    detail(R.string.p_noise, UP, { it.noise }) { d, v -> d.copy(noise = v) },
    detail(R.string.p_vignette, g = { it.vignette }) { d, v -> d.copy(vignette = v) },
    detail(R.string.p_grain, UP, { it.grain }) { d, v -> d.copy(grain = v) },
    detail(R.string.p_grain_size, UP, { it.grainSize }) { d, v -> d.copy(grainSize = v) },
    detail(R.string.p_bloom, UP, { it.bloom }) { d, v -> d.copy(bloom = v) },
    detail(R.string.p_halation, UP, { it.halation }) { d, v -> d.copy(halation = v) },
    detail(R.string.p_leak, UP, { it.leak }) { d, v -> d.copy(leak = v) },
)

@Composable
fun EditorScreen(uri: Uri, onClose: (saved: Uri?) -> Unit) {
    val model: EditorModel = viewModel(key = uri.toString())
    LaunchedEffect(uri) { model.open(uri) }
    var tool by rememberSaveable { mutableStateOf(Tool.LOOKS) }
    var comparing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    LaunchedEffect(tool) { model.setCropping(tool == Tool.CROP) }
    fun close() { if (model.changed && !model.saving) leaving = true else if (!model.saving) onClose(null) }
    BackHandler { close() }

    Box(Modifier.fillMaxSize().background(Ink.Black)) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth > maxHeight
            val bar: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Icons.Close, stringResource(R.string.cancel), ::close)
                    IconButton(Icons.Undo, stringResource(R.string.undo), model::undo, enabled = model.canUndo)
                    IconButton(Icons.Redo, stringResource(R.string.redo), model::redo, enabled = model.canRedo)
                    Box(Modifier.weight(1f))
                    IconButton(Icons.Wand, stringResource(R.string.enhance), model::enhance, enabled = model.image != null)
                    IconButton(Icons.Plus, stringResource(R.string.save_look), { naming = true }, enabled = model.changed)
                    PillButton(stringResource(R.string.save), { saveFailed = false; model.save { saved -> if (saved != null) onClose(saved) else saveFailed = true } }, Modifier.padding(start = 6.dp), primary = true, enabled = model.changed && !model.saving)
                }
            }
            val picture: @Composable (Modifier) -> Unit = { m ->
                Box(m.padding(8.dp), contentAlignment = Alignment.Center) {
                    val shown = if (comparing) model.original else model.image
                    when {
                        model.failed -> Txt(stringResource(R.string.msg_open_failed), color = Ink.Muted, align = TextAlign.Center)
                        shown == null -> Spinner()
                        tool == Tool.CROP && !comparing -> CropView(shown, model.recipe.geometry, { g -> model.change { it.copy(geometry = g) } }, model::commit)
                        else -> {
                            val hint = stringResource(R.string.compare)
                            Image(shown, hint, Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onPress = { comparing = true; tryAwaitRelease(); comparing = false }) }, contentScale = ContentScale.Fit)
                            if (tool == Tool.LIGHT || tool == Tool.CURVES || tool == Tool.GRADE) model.histogram?.let { HistogramView(it, Modifier.align(Alignment.TopStart)) }
                        }
                    }
                    if (model.saving) Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) { Spinner() }
                    if (saveFailed) Txt(stringResource(R.string.msg_save_failed), Modifier.align(Alignment.TopCenter).clip(CircleShape).background(Ink.Raised).padding(horizontal = 16.dp, vertical = 10.dp), size = 14.sp)
                }
            }
            val panel: @Composable () -> Unit = {
                Box(Modifier.fillMaxWidth().heightIn(min = 150.dp), contentAlignment = Alignment.Center) {
                    when (tool) {
                        Tool.LOOKS -> LooksPanel(model)
                        Tool.LIGHT -> ParamPanel(LIGHT, model)
                        Tool.COLOUR -> ParamPanel(COLOUR, model)
                        Tool.DETAIL -> ParamPanel(DETAIL, model)
                        Tool.CROP -> CropPanel(model)
                        Tool.CURVES -> CurvePanel(model)
                        Tool.MIXER -> MixerPanel(model)
                        Tool.GRADE -> GradePanel(model)
                        Tool.PORTRAIT -> PortraitPanel(model)
                        Tool.FRAME -> FrameStrip(model.recipe.frame, model.thumbs[model.recipe.lookId ?: "original"] ?: model.thumbs["original"]) { f -> model.apply { it.copy(frame = f) } }
                    }
                }
            }
            val tools: @Composable () -> Unit = {
                val haptics = LocalHaptics.current
                LazyRow(Modifier.fillMaxWidth().height(64.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(Tool.entries) { t ->
                        val on = t == tool
                        Column(
                            Modifier.width(72.dp).fillMaxHeight().selectable(on, null, null, role = Role.Tab) { haptics?.tick(); tool = t },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        ) {
                            Glyph(t.icon, tint = if (on) Ink.Accent else Ink.Text, size = 22.dp)
                            Txt(stringResource(t.label), size = 11.sp, color = if (on) Ink.Accent else Ink.Muted, lines = 1)
                        }
                    }
                }
            }
            if (wide) Row(Modifier.fillMaxSize()) {
                picture(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(380.dp).fillMaxHeight()) { bar(); Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { panel() }; tools() }
            } else Column(Modifier.fillMaxSize()) { bar(); picture(Modifier.weight(1f).fillMaxWidth()); panel(); tools() }
        }
        if (leaving) ConfirmDialog(stringResource(R.string.discard_title), stringResource(R.string.discard_body), stringResource(R.string.discard), { onClose(null) }) { leaving = false }
        if (naming) NameDialog({ naming = false }) { model.saveLook(it); naming = false; tool = Tool.LOOKS }
    }
}

@Composable
fun Spinner() {
    val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin")
    val a by spin.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "a")
    Canvas(Modifier.size(34.dp)) { drawArc(Ink.Accent, a, 270f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round)) }
}

@Composable
private fun NameDialog(onDismiss: () -> Unit, onName: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).pointerInput(Unit) { detectTapGestures { onDismiss() } }.windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(32.dp).clip(RoundedCornerShape(24.dp)).background(Ink.Raised).pointerInput(Unit) { detectTapGestures { } }.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Txt(stringResource(R.string.save_look), size = 18.sp, weight = FontWeight.SemiBold)
            val label = stringResource(R.string.look_name)
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.Surface).padding(14.dp)) {
                if (name.isEmpty()) Txt(label, color = Ink.Faint)
                BasicTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label }, singleLine = true, textStyle = TextStyle(color = Ink.Text, fontSize = 15.sp), cursorBrush = SolidColor(Ink.Accent))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(stringResource(R.string.cancel), onDismiss, Modifier.weight(1f))
                PillButton(stringResource(R.string.save), { onName(name) }, Modifier.weight(1f), primary = true, enabled = name.isNotBlank())
            }
        }
    }
}

@Composable
private fun LooksPanel(model: EditorModel) {
    val custom by LocalContext.current.app.looks.customLooks.collectAsStateWithLifecycle()
    val all = remember(custom) { Looks.all + custom }
    val current = all.firstOrNull { it.id == model.recipe.lookId }
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        LookStrip(all, model.recipe.lookId ?: "original", model.thumbs, { look -> model.apply { it.copy(lookId = look.id.takeIf { id -> id != "original" }, lookIntensity = 1f) } })
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (current != null) {
                Txt("${(model.recipe.lookIntensity * 100).roundToInt()}", Modifier.width(40.dp), size = 14.sp, color = Ink.Accent, weight = FontWeight.SemiBold, tabular = true)
                PercentRuler(model.recipe.lookIntensity, 0f..1f, { v -> model.change { it.copy(lookIntensity = v) } }, stringResource(R.string.intensity), Modifier.weight(1f), onSettled = model::commit)
                if (current.category == LookCategory.CUSTOM) IconButton(Icons.Trash, stringResource(R.string.delete), { model.deleteLook(current) })
            }
        }
    }
}

/** Round gauges to pick a value, one ruler to change it. */
@Composable
internal fun ParamPanel(params: List<Param>, model: EditorModel) {
    var index by rememberSaveable(params.first().label) { mutableIntStateOf(0) }
    val haptics = LocalHaptics.current
    val p = params[index.coerceIn(params.indices)]
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(params.size) { i ->
                val q = params[i]
                val v = q.get(model.recipe)
                val on = i == index
                Column(Modifier.width(76.dp).selectable(on, null, null, role = Role.Tab) { haptics?.tick(); index = i }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                            drawCircle(if (on) Color(0xFF55555C) else Ink.Line, style = Stroke(2.dp.toPx()))
                            val sweep = v / (if (v < 0) -q.range.start else q.range.endInclusive) * 360f
                            if (v != 0f) drawArc(Ink.Accent, -90f, sweep, false, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round))
                        }
                        Txt("${(v * 100).roundToInt()}", size = 14.sp, tabular = true, weight = FontWeight.SemiBold, color = if (v != 0f) Ink.Accent else if (on) Ink.Text else Ink.Muted)
                    }
                    Txt(stringResource(q.label), size = 11.sp, color = if (on) Ink.Text else Ink.Muted, lines = 1, align = TextAlign.Center)
                }
            }
        }
        androidx.compose.runtime.key(p.label) {
            PercentRuler(p.get(model.recipe), p.range, { v -> model.change { p.set(it, v) } }, stringResource(p.label), Modifier.padding(horizontal = 16.dp), onSettled = model::commit)
        }
    }
}

@Composable
private fun PortraitPanel(model: EditorModel) {
    val portrait = model.recipe.portrait
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val possible = model.subject != SubjectState.NONE
        Row(
            Modifier.fillMaxWidth().switchRow(portrait != null, possible) { on -> model.setPortrait(if (on) PortraitRecipe() else null); model.commit() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Txt(stringResource(R.string.background_blur), weight = FontWeight.Medium)
                Txt(
                    stringResource(when (model.subject) { SubjectState.NONE -> R.string.portrait_none; SubjectState.SEARCHING -> R.string.portrait_searching; else -> R.string.portrait_explain }),
                    size = 13.sp, color = Ink.Muted,
                )
            }
            Switch(portrait != null, possible)
        }
        if (portrait != null && model.subject == SubjectState.FOUND) {
            val i = APERTURES.indices.minBy { abs(APERTURES[it] - portrait.aperture) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt("ƒ${APERTURES[i]}", Modifier.width(56.dp), color = Ink.Accent, weight = FontWeight.SemiBold, tabular = true)
                Ruler(i, APERTURES.size, { model.setPortrait(PortraitRecipe(APERTURES[it])) }, stringResource(R.string.aperture), "ƒ${APERTURES[i]}", Modifier.weight(1f), major = 3, spacing = 14.dp, onSettled = model::commit)
            }
        }
    }
}
