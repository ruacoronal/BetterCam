package com.bettercam.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.bettercam.app.R
import com.bettercam.app.ui.kit.Choices
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.PercentRuler
import com.bettercam.app.ui.kit.Ruler
import com.bettercam.imaging.Geometry
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN_SIDE = 0.08f

/** Drags the edges in [grab] (or the whole box) by a normalised offset. */
internal fun moveCrop(g: Geometry, dx: Float, dy: Float, left: Boolean, top: Boolean, right: Boolean, bottom: Boolean): Geometry {
    if (!left && !top && !right && !bottom) {
        val x = dx.coerceIn(-g.left, 1f - g.right)
        val y = dy.coerceIn(-g.top, 1f - g.bottom)
        return g.copy(left = g.left + x, right = g.right + x, top = g.top + y, bottom = g.bottom + y)
    }
    return g.copy(
        left = if (left) (g.left + dx).coerceIn(0f, g.right - MIN_SIDE) else g.left,
        right = if (right) (g.right + dx).coerceIn(g.left + MIN_SIDE, 1f) else g.right,
        top = if (top) (g.top + dy).coerceIn(0f, g.bottom - MIN_SIDE) else g.top,
        bottom = if (bottom) (g.bottom + dy).coerceIn(g.top + MIN_SIDE, 1f) else g.bottom,
    )
}

/** The largest centred box of [ratio] (width / height in pixels) for a frame of [frame] ratio. */
internal fun cropFor(g: Geometry, frame: Float, ratio: Float?): Geometry {
    if (ratio == null) return g
    val w = if (ratio >= frame) 1f else ratio / frame
    val h = if (ratio >= frame) frame / ratio else 1f
    return g.copy(left = (1 - w) / 2, right = (1 + w) / 2, top = (1 - h) / 2, bottom = (1 + h) / 2)
}

@Composable
internal fun CropView(image: ImageBitmap, geometry: Geometry, onChange: (Geometry) -> Unit, onDone: () -> Unit) {
    val now by rememberUpdatedState(geometry)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    Box(Modifier.fillMaxSize().padding(14.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(image.width.toFloat() / image.height, matchHeightConstraintsFirst = false).fillMaxSize()) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val g = now
                    val reach = 28.dp.toPx()
                    val p = down.position
                    val box = Rect(g.left * size.width, g.top * size.height, g.right * size.width, g.bottom * size.height)
                    val inX = p.x in box.left - reach..box.right + reach
                    val inY = p.y in box.top - reach..box.bottom + reach
                    val l = inY && abs(p.x - box.left) < reach
                    val r = inY && !l && abs(p.x - box.right) < reach
                    val t = inX && abs(p.y - box.top) < reach
                    val b = inX && !t && abs(p.y - box.bottom) < reach
                    drag(down.id) { c ->
                        val d = c.position - p
                        c.consume()
                        change(moveCrop(g, d.x / size.width, d.y / size.height, l, t, r, b))
                    }
                    done()
                }
            }) {
                val box = Rect(geometry.left * size.width, geometry.top * size.height, geometry.right * size.width, geometry.bottom * size.height)
                clipRect(box.left, box.top, box.right, box.bottom, ClipOp.Difference) { drawRect(Color(0x99000000)) }
                for (i in 1..2) {
                    val x = box.left + box.width * i / 3
                    val y = box.top + box.height * i / 3
                    drawLine(Color.White.copy(alpha = 0.4f), Offset(x, box.top), Offset(x, box.bottom), 1.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.4f), Offset(box.left, y), Offset(box.right, y), 1.dp.toPx())
                }
                drawRect(Color.White, box.topLeft, Size(box.width, box.height), style = Stroke(1.5.dp.toPx()))
                val arm = 20.dp.toPx()
                val w = 4.dp.toPx()
                for ((c, sx, sy) in listOf(Triple(box.topLeft, 1f, 1f), Triple(box.topRight, -1f, 1f), Triple(box.bottomLeft, 1f, -1f), Triple(box.bottomRight, -1f, -1f))) {
                    drawLine(Color.White, c, c + Offset(arm * sx, 0f), w, StrokeCap.Round)
                    drawLine(Color.White, c, c + Offset(0f, arm * sy), w, StrokeCap.Round)
                }
            }
        }
    }
}

private enum class Warp { STRAIGHTEN, VERTICAL, HORIZONTAL }

@Composable
internal fun CropPanel(model: EditorModel) {
    val g = model.recipe.geometry
    var warp by rememberSaveable { mutableStateOf(Warp.STRAIGHTEN) }
    val frame = if (g.turns % 2 == 0) model.sourceRatio else 1f / model.sourceRatio
    var ratio by rememberSaveable { mutableStateOf<String?>(null) }
    fun turned(block: (Geometry) -> Geometry) = model.apply { it.copy(geometry = block(it.geometry)) }
    val free = stringResource(R.string.crop_free)
    val original = stringResource(R.string.look_original)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            // A turn changes which way "left" points, so the crop starts over.
            IconButton(Icons.Rotate, stringResource(R.string.rotate), { ratio = null; turned { Geometry(turns = (it.turns + 3) % 4, flip = it.flip, straighten = it.straighten) } })
            IconButton(Icons.Mirror, stringResource(R.string.mirror), { turned { it.copy(flip = !it.flip, straighten = -it.straighten, left = 1f - it.right, right = 1f - it.left, perspectiveX = -it.perspectiveX) } })
            Choices(Warp.entries, warp, { stringResource(when (it) { Warp.STRAIGHTEN -> R.string.straighten; Warp.VERTICAL -> R.string.vertical; Warp.HORIZONTAL -> R.string.horizontal }) }, { warp = it }, Modifier.weight(1f, fill = false))
            IconButton(Icons.Reset, stringResource(R.string.reset), { ratio = null; model.resetGeometry() }, enabled = !g.isIdentity)
        }
        androidx.compose.runtime.key(warp) {
            val m = Modifier.padding(horizontal = 16.dp)
            when (warp) {
                Warp.STRAIGHTEN -> Ruler((g.straighten * 2).roundToInt() + 90, 181, { v -> model.change { it.copy(geometry = it.geometry.copy(straighten = (v - 90) / 2f)) } }, stringResource(R.string.straighten), "${g.straighten}°", m, major = 10, origin = 90, onSettled = model::commit)
                Warp.VERTICAL -> PercentRuler(g.perspectiveY, -1f..1f, { v -> model.change { it.copy(geometry = it.geometry.copy(perspectiveY = v)) } }, stringResource(R.string.vertical), m, onSettled = model::commit)
                Warp.HORIZONTAL -> PercentRuler(g.perspectiveX, -1f..1f, { v -> model.change { it.copy(geometry = it.geometry.copy(perspectiveX = v)) } }, stringResource(R.string.horizontal), m, onSettled = model::commit)
            }
        }
        val portrait = frame < 1f
        val options = listOf(null, "original", "1:1", "4:5", "3:4", "2:3", "9:16")
        Choices(options, ratio, { when (it) { null -> free; "original" -> original; else -> if (portrait || it == "1:1") it else it.split(":").reversed().joinToString(":") } }, { pick ->
            ratio = pick
            val value = when (pick) {
                null -> null
                "original" -> frame
                else -> pick.split(":").let { (a, b) -> a.toFloat() / b.toFloat() }.let { if (portrait || it == 1f) it else 1f / it }
            }
            if (value != null) turned { cropFor(it, frame, value) }
        }, Modifier.padding(horizontal = 12.dp))
    }
}
