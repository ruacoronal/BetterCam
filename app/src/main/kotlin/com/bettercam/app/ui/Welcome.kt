package com.bettercam.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bettercam.app.R
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.PillButton
import com.bettercam.app.ui.kit.Txt

/** First launch, and later whenever the camera permission is missing. */
@Composable
fun Welcome(blocked: Boolean, onContinue: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(28.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(120.dp).align(Alignment.CenterHorizontally))
            Txt(stringResource(R.string.app_name), size = 32.sp, weight = FontWeight.SemiBold)
            Point(Icons.Moon, R.string.intro_capture, R.string.intro_capture_body)
            Point(Icons.Looks, R.string.intro_looks, R.string.intro_looks_body)
            Point(Icons.Lock, R.string.intro_private, R.string.intro_private_body)
            if (blocked) Txt(stringResource(R.string.permission_blocked), size = 14.sp, color = Ink.Accent)
            PillButton(stringResource(if (blocked) R.string.open_settings else R.string.continue_), onContinue, Modifier.fillMaxWidth(), primary = true)
        }
    }
}

@Composable
private fun Point(icon: ImageVector, title: Int, body: Int) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Glyph(icon, tint = Ink.Accent, size = 26.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Txt(stringResource(title), weight = FontWeight.SemiBold)
        Txt(stringResource(body), size = 14.sp, color = Ink.Muted)
    }
}
