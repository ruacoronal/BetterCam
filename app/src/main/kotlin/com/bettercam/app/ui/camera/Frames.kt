package com.bettercam.app.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bettercam.app.R
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.Txt
import com.bettercam.imaging.PhotoFrame

@Composable
fun frameName(frame: PhotoFrame) = stringResource(
    when (frame) {
        PhotoFrame.NONE -> R.string.off
        PhotoFrame.CLASSIC -> R.string.frame_classic
        PhotoFrame.WIDE -> R.string.frame_wide
        PhotoFrame.MINI -> R.string.frame_mini
        PhotoFrame.BLACK -> R.string.frame_black
        PhotoFrame.BORDER -> R.string.frame_border
        PhotoFrame.FILM -> R.string.looks_film
    },
)

/** Where the picture and its paper lie inside an area, both as large as fits. */
class FramePlace(val picture: Rect, val card: Rect)

fun PhotoFrame.place(area: Size, photoRatio: Float): FramePlace {
    val ratio = window ?: photoRatio
    val w = minOf(area.width / (1 + 2 * side), area.height / (1 / ratio + top + bottom))
    val h = w / ratio
    val card = Size(w * (1 + 2 * side), h + w * (top + bottom))
    val at = Offset((area.width - card.width) / 2, (area.height - card.height) / 2)
    return FramePlace(Rect(at + Offset(w * side, w * top), Size(w, h)), Rect(at, card))
}

private val PhotoFrame.ink get() = Color(0xFF000000.toInt() or paper)

/** Paper everywhere on the card but where the picture shows. */
fun DrawScope.drawPaper(frame: PhotoFrame, place: FramePlace) {
    val p = place.picture
    drawPath(Path().apply { fillType = PathFillType.EvenOdd; addRect(place.card); addRect(p) }, frame.ink)
    if (frame != PhotoFrame.FILM) {
        drawRect(Color.Black.copy(alpha = 0.18f), p.topLeft, p.size, style = Stroke(1.dp.toPx()))
        return
    }
    val pitch = place.card.width / 8
    val hole = Size(pitch * 0.40f, p.width * frame.top * 0.48f)
    for (i in 0 until 8) for (y in listOf(place.card.top + p.width * frame.top * 0.42f, place.card.bottom - p.width * frame.top * 0.42f)) {
        drawRoundRect(Color(0xFFFAF9F6), Offset(place.card.left + pitch * (i + 0.5f) - hole.width / 2, y - hole.height / 2), hole, CornerRadius(pitch * 0.05f))
    }
}

/** Shared by the camera and the editor. */
@Composable
fun FrameStrip(selected: PhotoFrame, image: ImageBitmap?, onSelect: (PhotoFrame) -> Unit) {
    val haptics = LocalHaptics.current
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(PhotoFrame.entries) { frame ->
            val on = frame == selected
            Column(
                Modifier.width(76.dp).selectable(on, null, null, role = Role.RadioButton) { haptics?.tick(); onSelect(frame) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Canvas(Modifier.size(76.dp)) {
                    val space = 7.dp.toPx()
                    val place = frame.place(Size(size.width - 2 * space, size.height - 2 * space), 1f)
                    val moved = FramePlace(place.picture.translate(space, space), place.card.translate(space, space))
                    val p = moved.picture
                    if (image != null) {
                        val side = minOf(image.width, image.height)
                        val ratio = p.width / p.height
                        val cut = if (ratio >= 1f) IntSize(side, (side / ratio).toInt()) else IntSize((side * ratio).toInt(), side)
                        drawImage(image, IntOffset((image.width - cut.width) / 2, (image.height - cut.height) / 2), cut, IntOffset(p.left.toInt(), p.top.toInt()), IntSize(p.width.toInt(), p.height.toInt()))
                    } else drawRect(Color(0xFF55555C), p.topLeft, p.size)
                    if (frame != PhotoFrame.NONE) drawPaper(frame, moved)
                    if (on) {
                        val c = moved.card.inflate(4.dp.toPx())
                        drawRoundRect(Ink.Accent, c.topLeft, c.size, CornerRadius(5.dp.toPx()), style = Stroke(2.dp.toPx()))
                    }
                }
                Txt(frameName(frame), size = 11.sp, color = if (on) Ink.Accent else Ink.Muted, lines = 1, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
