package com.bettercam.imaging

import kotlinx.serialization.Serializable

/**
 * Paper around a picture. Margins are shares of the picture's width.
 * [window] is the picture's own width over height, null keeps the photo's.
 */
@Serializable
enum class PhotoFrame(val window: Float?, val side: Float, val top: Float, val bottom: Float, val paper: Int) {
    NONE(null, 0f, 0f, 0f, 0),
    CLASSIC(79f / 77f, 0.057f, 0.080f, 0.285f, 0xF5F2EA),
    WIDE(99f / 62f, 0.045f, 0.060f, 0.185f, 0xF5F2EA),
    MINI(46f / 62f, 0.087f, 0.150f, 0.370f, 0xF7F5EF),
    BLACK(79f / 77f, 0.057f, 0.080f, 0.285f, 0x19191B),
    BORDER(null, 0.045f, 0.045f, 0.045f, 0xFFFFFF),
    FILM(null, 0.012f, 0.120f, 0.120f, 0x100F0E);

    /** Where a caption goes: its centre and height as shares of the finished card. */
    fun caption(cardHeight: Float, width: Float): Pair<Float, Float> = (1f - bottom * width / cardHeight / 2f) to (bottom * width * 0.42f / cardHeight)
}

object InstantFrame {
    /** Cuts [photo], which must be upright, to the frame's window and lays it on paper. */
    fun apply(photo: Raster, frame: PhotoFrame): Raster {
        if (frame == PhotoFrame.NONE) return photo
        val image = window(photo, frame)
        val w = image.width
        val h = image.height
        val side = Math.round(w * frame.side)
        val top = Math.round(w * frame.top)
        val bottom = Math.round(w * frame.bottom)
        val cw = w + side * 2
        val ch = h + top + bottom
        val out = Raster(cw, ch)
        val round = if (frame == PhotoFrame.FILM || frame == PhotoFrame.BORDER) 0f else w * 0.008f
        val bevel = w * 0.004f
        val dark = frame.paper < 0x808080
        val card = frame != PhotoFrame.FILM && frame != PhotoFrame.BORDER
        val cell = maxOf(1f, w / 900f)
        val pr = frame.paper ushr 16 and 0xFF
        val pg = frame.paper ushr 8 and 0xFF
        val pb = frame.paper and 0xFF
        // Eight sprocket holes to a frame, as on real film.
        val pitch = cw / 8f
        Parallel.rows(ch) { from, to ->
            for (y in from until to) for (x in 0 until cw) {
                val px = x - side
                val py = y - top
                val d = outside(px + 0.5f, py + 0.5f, w.toFloat(), h.toFloat(), round)
                val i = y * cw + x
                if (d <= -1f && px in 0 until w && py in 0 until h) {
                    // The sheet covers the emulsion's rim, which therefore lies in its shadow.
                    val shade = if (card && d > -bevel * 3) 1f - 0.22f * (1f + d / (bevel * 3)) else 1f
                    val p = image.pixels[py * w + px]
                    out.pixels[i] = if (shade == 1f) p else pack(((p ushr 16 and 0xFF) * shade).toInt(), ((p ushr 8 and 0xFF) * shade).toInt(), ((p and 0xFF) * shade).toInt())
                    continue
                }
                var add = 0f
                if (frame != PhotoFrame.BORDER) {
                    add = Finish.grain(x / cell, y / cell) * 1.6f + Finish.grain(x / (cell * 9), y / (cell * 9)) * 1.2f
                    if (card && d in 0f..bevel) add += (if (py < h / 2) -26f else 5f) * (1f - d / bevel) * if (dark) 0.6f else 1f
                    if (card) add -= 5f * y / ch
                }
                if (frame == PhotoFrame.FILM) {
                    val hx = abs((x + 0.5f) % pitch - pitch / 2) - pitch * 0.20f
                    val hy = abs((if (py < 0) y + 0.5f else ch - y - 0.5f) - top * 0.42f) - top * 0.24f
                    val r = pitch * 0.05f
                    val gone = Math.hypot(maxOf(hx + r, 0f).toDouble(), maxOf(hy + r, 0f).toDouble()).toFloat() - r
                    if (gone < 0f) { out.pixels[i] = pack(250, 249, 246); continue }
                }
                out.pixels[i] = pack((pr + add).toInt().coerceIn(0, 255), (pg + add).toInt().coerceIn(0, 255), (pb + add).toInt().coerceIn(0, 255))
            }
        }
        return out
    }

    private fun abs(v: Float) = if (v < 0) -v else v

    /** Signed distance to a rounded rectangle, negative inside. */
    private fun outside(x: Float, y: Float, w: Float, h: Float, r: Float): Float {
        val dx = abs(x - w / 2) - w / 2 + r
        val dy = abs(y - h / 2) - h / 2 + r
        return Math.hypot(maxOf(dx, 0f).toDouble(), maxOf(dy, 0f).toDouble()).toFloat() + minOf(maxOf(dx, dy), 0f) - r
    }

    fun window(photo: Raster, frame: PhotoFrame): Raster {
        val wanted = frame.window ?: return photo
        val now = photo.width.toFloat() / photo.height
        val w = if (now > wanted) (photo.height * wanted).toInt() else photo.width
        val h = if (now > wanted) photo.height else (photo.width / wanted).toInt()
        if (w >= photo.width - 1 && h >= photo.height - 1) return photo
        return GeometryOps.crop(photo, (photo.width - w) / 2, (photo.height - h) / 2, w, h)
    }
}
