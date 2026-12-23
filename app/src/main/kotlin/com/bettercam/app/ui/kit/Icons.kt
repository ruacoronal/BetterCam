package com.bettercam.app.ui.kit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** BetterCam's own line icons: 24 grid, 1.7 stroke, round caps. */
object Icons {
    private fun circle(x: Float, y: Float, r: Float) = "M${x - r},${y}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0"

    private fun line(name: String, path: String, fill: String? = null, mirrored: Boolean = false): ImageVector {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = mirrored)
        if (fill != null) b.addPath(addPathNodes(fill), fill = SolidColor(Color.White))
        if (path.isNotEmpty()) b.addPath(
            addPathNodes(path), stroke = SolidColor(Color.White), strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        return b.build()
    }

    private const val BOLT = "M13,3L5.5,13.5H11L10,21L18,10H12.2Z"
    val FlashOn = line("flash", "", BOLT)
    val FlashAuto = line("flashAuto", "M15.5,20L18,13.5L20.5,20M16.3,18H19.7", "M10.5,3L4,12.5H8.8L8,19.5L15,9.8H10Z")
    val FlashOff = line("flashOff", "M4,4L20,20M9.2,8.3L5.5,13.5H11L10,21L14,15.4M11.2,5.5L13,3L12.2,10H18L16.4,12.2")
    val Torch = line("torch", "M8,3H16V7L14,10V20A1,1 0 0,1 13,21H11A1,1 0 0,1 10,20V10L8,7ZM8,7H16M12,13V14.5")
    val Timer = line("timer", circle(12f, 13f, 7.5f) + "M12,13L15,10M9.5,2.8H14.5")
    val Aspect = line("aspect", "M5,5H19A1.5,1.5 0 0,1 20.5,6.5V17.5A1.5,1.5 0 0,1 19,19H5A1.5,1.5 0 0,1 3.5,17.5V6.5A1.5,1.5 0 0,1 5,5ZM7,11V8.5H9.5M17,13V15.5H14.5")
    val Grid = line("grid", "M4,4H20V20H4ZM9.33,4V20M14.66,4V20M4,9.33H20M4,14.66H20")
    val Level = line("level", "M3,12H7.5M16.5,12H21" + circle(12f, 12f, 2.5f))
    val Settings = line("settings", circle(12f, 12f, 3f) + "M12,3V5.2M12,18.8V21M3,12H5.2M18.8,12H21M5.64,5.64L7.2,7.2M16.8,16.8L18.36,18.36M5.64,18.36L7.2,16.8M16.8,7.2L18.36,5.64" + circle(12f, 12f, 6.5f))
    val ChevronUp = line("up", "M6,14.5L12,8.5L18,14.5")
    val ChevronDown = line("down", "M6,9.5L12,15.5L18,9.5")
    val Back = line("back", "M14.5,5.5L8,12L14.5,18.5", mirrored = true)
    val Forward = line("forward", "M9.5,5.5L16,12L9.5,18.5", mirrored = true)
    val Flip = line("flip", "M4.2,10.5A8,8 0 0,1 18.5,7.3M19.8,13.5A8,8 0 0,1 5.5,16.7M18.8,3.5V7.5H14.8M5.2,20.5V16.5H9.2")
    val Looks = line("looks", circle(12f, 8.6f, 5f) + circle(8.4f, 14.8f, 5f) + circle(15.6f, 14.8f, 5f))
    val Moon = line("moon", "M19.5,14.2A8,8 0 1,1 9.8,4.5A6.4,6.4 0 0,0 19.5,14.2Z")
    val Close = line("close", "M6,6L18,18M18,6L6,18")
    val Check = line("check", "M5,12.5L10,17.5L19.5,7")
    val Share = line("share", "M12,15V3.5M7.8,7.5L12,3.3L16.2,7.5M7.5,11H5.5V20.5H18.5V11H16.5")
    val Trash = line("trash", "M4.5,6.5H19.5M9,6.5V4H15V6.5M6.5,6.5L7.4,20.5H16.6L17.5,6.5M10.2,10.5V16.5M13.8,10.5V16.5")
    val Sliders = line("sliders", "M4,7H11M17,7H20M4,17H7M13,17H20" + circle(14f, 7f, 2.6f) + circle(10f, 17f, 2.6f))
    val Info = line("info", circle(12f, 12f, 8.5f) + "M12,11V16.5M12,7.7V7.8")
    val Play = line("play", "", "M8,5.2V18.8A0.8,0.8 0 0,0 9.2,19.5L19.6,12.7A0.8,0.8 0 0,0 19.6,11.3L9.2,4.5A0.8,0.8 0 0,0 8,5.2Z")
    val Pause = line("pause", "", "M7,5H10V19H7ZM14,5H17V19H14Z")
    val Crop = line("crop", "M7,2.5V17H21.5M2.5,7H17V21.5")
    val Rotate = line("rotate", "M4.5,13A7.5,7.5 0 1,0 7,6.7L4.5,9M4.5,4.5V9H9")
    val Mirror = line("mirror", "M12,3.5V20.5M9,7V17H3.5ZM15,7V17H20.5Z")
    val Undo = line("undo", "M8.5,5L4.5,9L8.5,13M4.5,9H14A5.2,5.2 0 0,1 14,19.4H9")
    val Redo = line("redo", "M15.5,5L19.5,9L15.5,13M19.5,9H10A5.2,5.2 0 0,0 10,19.4H15")
    val Wand = line("wand", "M4,20L14.5,9.5M12.8,7.8L16.2,11.2M17.5,3V6M16,4.5H19M20,12V14M19,13H21M9.5,3.5V5.5M8.5,4.5H10.5")
    val Sun = line("sun", circle(12f, 12f, 3.8f) + "M12,3V5M12,19V21M3,12H5M19,12H21M5.6,5.6L7,7M17,17L18.4,18.4M5.6,18.4L7,17M17,7L18.4,5.6")
    val Lock = line("lock", "M6,10.5H18V20H6ZM8.5,10.5V7.5A3.5,3.5 0 0,1 15.5,7.5V10.5")
    val Code = line("code", "M4,4H10V10H4ZM14,4H20V10H14ZM4,14H10V20H4ZM14,14H16.5V16.5H14ZM20,14V16M17.5,20H20V18M14,20V19")
    val Mic = line("mic", "M9,6A3,3 0 0,1 15,6V11.5A3,3 0 0,1 9,11.5ZM5.5,11.5A6.5,6.5 0 0,0 18.5,11.5M12,18V21")
    val MicOff = line("micOff", "M4,4L20,20M9,9V11.5A3,3 0 0,0 13.6,14M15,11V6A3,3 0 0,0 9.2,4.9M5.5,11.5A6.5,6.5 0 0,0 15.8,16.7M18.3,12.8A6.5,6.5 0 0,0 18.5,11.5M12,18V21")
    val Histogram = line("histogram", "M3.5,19.5H20.5M4,19C7,19 7.5,8 10,8C12.3,8 12,14 14,14C15.6,14 15.5,5.5 17.2,5.5C19,5.5 18.5,19 20,19")
    val Zebra = line("zebra", "M4,4H20V20H4ZM4,11L11,4M4,18L18,4M8,20L20,8M15,20L20,15")
    val Peaking = line("peaking", "M3,19L9.5,8L13.5,14.5L16,11L21,19Z")
    val Palette = line("palette", "M12,3.5A8.5,8.5 0 1,0 12,20.5C13.6,20.5 13.9,19.3 13.2,18.3C12.4,17 13.1,15.5 14.8,15.5H17.2A3.3,3.3 0 0,0 20.5,12.2C20.5,7.2 16.7,3.5 12,3.5ZM7.6,12.2V12.3M9.7,8.2V8.3M14.2,7.9V8M17,11V11.1")
    val Curve = line("curve", "M4,4V20H20M4,20C11,20 9.5,6 20,6")
    val Plus = line("plus", "M12,5V19M5,12H19")
    val Import = line("import", "M12,3.5V14.5M7.8,10.5L12,14.7L16.2,10.5M4.5,16V20.5H19.5V16")
    val Gallery = line("gallery", "M4,5H20V19H4ZM4,16L9,11L13,15L15.5,12.5L20,17M15.5,8.8V8.9")
    val Person = line("person", circle(12f, 8f, 3.8f) + "M4.8,20A7.2,7.2 0 0,1 19.2,20")
    val Aperture = line("aperture", circle(12f, 12f, 8.5f) + "M14.6,7.5L19.2,16M17.2,12H7.6M14.6,16.5L9.6,8M9.4,16.5L4.8,8M6.8,12H16.4M9.4,7.5L14.4,16")
    val Sound = line("sound", "M4,9.5V14.5H7.5L12,18.5V5.5L7.5,9.5ZM15.5,9A4.2,4.2 0 0,1 15.5,15M18,6.5A7.8,7.8 0 0,1 18,17.5")
    val Mute = line("mute", "M4,9.5V14.5H7.5L12,18.5V5.5L7.5,9.5ZM16,9.5L21,14.5M21,9.5L16,14.5")
    val Speed = line("speed", "M4.6,17.5A8.7,8.7 0 1,1 19.4,17.5M12,13.5L16,8.5")
    val Cut = line("cut", circle(6.5f, 6.5f, 2.6f) + circle(6.5f, 17.5f, 2.6f) + "M8.6,8.1L20,17M8.6,15.9L20,7")
    val Reset = line("reset", "M4.5,13A7.5,7.5 0 1,0 7,6.7L4.5,9M4.5,4.5V9H9M12,9.5V13.2L14.5,14.7")
    val Detail = line("detail", "M12,3.5L20,20H4ZM12,3.5V20M12,9L16.5,20M12,14L14,20")
    val Steady = line("steady", "M4,8V5.5A1.5,1.5 0 0,1 5.5,4H8M16,4H18.5A1.5,1.5 0 0,1 20,5.5V8M20,16V18.5A1.5,1.5 0 0,1 18.5,20H16M8,20H5.5A1.5,1.5 0 0,1 4,18.5V16" + circle(12f, 12f, 3.4f))
    val Hdr = line("hdr", circle(12f, 12f, 8.5f), "M12,3.5A8.5,8.5 0 0,1 12,20.5Z")
    val Interval = line("interval", "M12,7V12L15.2,14M12,3.5A8.5,8.5 0 1,1 5.2,6.9", circle(7.6f, 4.8f, 1.1f))
    val Bracket = line("bracket", "M4.5,8H10.5M7.5,5V11M13.5,16.5H19.5M18.5,5L5.5,19")
    val Meter = line("meter", "M3.5,8V5H7.5M16.5,5H20.5V8M20.5,16V19H16.5M7.5,19H3.5V16" + circle(12f, 12f, 3.6f), circle(12f, 12f, 1.3f))
    val Frame = line("frame", "M5,3.5H19V20.5H5ZM7.8,6.3H16.2V14.8H7.8Z")
    val Chip = line("chip", "M7,7H17V17H7ZM10,3.5V7M14,3.5V7M10,17V20.5M14,17V20.5M3.5,10H7M3.5,14H7M17,10H20.5M17,14H20.5")
    val Globe = line("globe", circle(12f, 12f, 8.5f) + "M3.5,12H20.5M12,3.5C8.5,7 8.5,17 12,20.5C15.5,17 15.5,7 12,3.5Z")
    val Video = line("video", "M4,6.5H15V17.5H4ZM15,10.5L20.5,7.5V16.5L15,13.5")
    val Camera = line("camera", "M4,7.5H7.6L9.2,5H14.8L16.4,7.5H20V19H4Z" + circle(12f, 13f, 3.4f))
    val Compare = line("compare", "M12,3V21M9,6H4V18H9M15,6H20V18H15")
}
