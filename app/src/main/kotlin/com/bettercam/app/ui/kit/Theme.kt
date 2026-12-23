package com.bettercam.app.ui.kit

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Neutral greys only: a tinted interface would bias how people judge colour. One accent marks state. */
object Ink {
    val Black = Color(0xFF000000)
    val Surface = Color(0xFF111113)
    val Raised = Color(0xFF1E1E21)
    val Line = Color(0xFF2E2E33)
    val Text = Color(0xFFF5F5F7)
    val Muted = Color(0xFFA1A1A8)
    val Faint = Color(0xFF6A6A72)
    val Accent = Color(0xFFFFD60A)
    val Record = Color(0xFFFF453A)
    val Good = Color(0xFF6FD98A)
    val Scrim = Color(0x73000000)
}

@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 15.sp,
    color: Color = Ink.Text,
    weight: FontWeight = FontWeight.Normal,
    align: TextAlign = TextAlign.Start,
    lines: Int = Int.MAX_VALUE,
    tabular: Boolean = false,
) = BasicText(
    text, modifier,
    style = TextStyle(
        color = color, fontSize = size, fontWeight = weight, textAlign = align, lineHeight = size * 1.35f,
        fontFeatureSettings = if (tabular) "tnum" else null,
    ),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

/** Touch feedback that respects the in-app switch as well as the system one. */
class Haptics(private val view: View, private val enabled: () -> Boolean) {
    fun tick() = play(HapticFeedbackConstants.CLOCK_TICK)
    fun tap() = play(HapticFeedbackConstants.VIRTUAL_KEY)
    fun firm() = play(HapticFeedbackConstants.LONG_PRESS)
    private fun play(kind: Int) { if (enabled()) view.performHapticFeedback(kind) }
}

val LocalHaptics = compositionLocalOf<Haptics?> { null }
