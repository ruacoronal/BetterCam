package com.bettercam.app.ui.gallery

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bettercam.app.R
import com.bettercam.app.app
import com.bettercam.app.media.MediaItem
import com.bettercam.app.ui.kit.Glyph
import com.bettercam.app.ui.kit.IconButton
import com.bettercam.app.ui.kit.Icons
import com.bettercam.app.ui.kit.Ink
import com.bettercam.app.ui.kit.LocalHaptics
import com.bettercam.app.ui.kit.PillButton
import com.bettercam.app.ui.kit.Txt
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun share(context: Context, items: List<MediaItem>) {
    if (items.isEmpty()) return
    val type = if (items.all { it.isVideo }) "video/*" else if (items.none { it.isVideo }) "image/*" else "*/*"
    val send = if (items.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, items[0].uri)
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.uri }))
    context.startActivity(Intent.createChooser(send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}

/** Deletes, going through the system dialog for files another install of the app created. */
@Composable
private fun rememberDeleter(onDone: () -> Unit): (List<MediaItem>) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { if (it.resultCode == Activity.RESULT_OK) onDone() }
    return { items ->
        scope.launch {
            val ask = context.app.media.delete(items)
            if (ask == null) onDone() else launcher.launch(IntentSenderRequest.Builder(ask.intentSender).build())
        }
    }
}

@Composable
fun GalleryScreen(show: Uri?, onShown: () -> Unit, onBack: () -> Unit, onEdit: (Uri) -> Unit, onEditVideo: (Uri) -> Unit) {
    val context = LocalContext.current
    val items by context.app.library.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var visit by rememberSaveable { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var confirm by remember { mutableStateOf<List<MediaItem>?>(null) }
    val grid = rememberLazyGridState()
    val haptics = LocalHaptics.current
    val delete = rememberDeleter { selected = emptySet() }

    // A copy that was just saved opens as soon as the library knows it.
    LaunchedEffect(show, items) {
        val saved = show?.lastPathSegment?.toLongOrNull()?.let { id -> items.firstOrNull { it.id == id } } ?: return@LaunchedEffect
        open = saved.id
        visit++
        onShown()
    }
    BackHandler { if (selected.isNotEmpty()) selected = emptySet() else onBack() }
    Box(Modifier.fillMaxSize().background(Ink.Black)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected.isEmpty()) {
                    IconButton(Icons.Back, stringResource(R.string.back), onBack)
                    Txt(stringResource(R.string.gallery), Modifier.weight(1f).padding(start = 4.dp), size = 20.sp, weight = FontWeight.SemiBold)
                } else {
                    val chosen = items.filter { it.id in selected }
                    IconButton(Icons.Close, stringResource(R.string.cancel), { selected = emptySet() })
                    Txt(pluralStringResource(R.plurals.selected, selected.size, selected.size), Modifier.weight(1f).padding(start = 4.dp), weight = FontWeight.SemiBold)
                    IconButton(Icons.Share, stringResource(R.string.share), { share(context, chosen) })
                    IconButton(Icons.Trash, stringResource(R.string.delete), { confirm = chosen })
                }
            }
            if (items.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                    Glyph(Icons.Gallery, tint = Ink.Faint, size = 44.dp)
                    Txt(stringResource(R.string.gallery_empty), color = Ink.Muted, align = TextAlign.Center)
                }
            } else {
                val zone = remember { ZoneId.systemDefault() }
                val days = remember(items) { items.groupBy { Instant.ofEpochMilli(it.takenAt).atZone(zone).toLocalDate() }.toList() }
                LazyVerticalGrid(GridCells.Adaptive(108.dp), state = grid, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for ((day, group) in days) {
                        item(key = "d$day", span = { GridItemSpan(maxLineSpan) }) { Txt(dayLabel(day), Modifier.padding(start = 14.dp, top = 18.dp, bottom = 8.dp), size = 15.sp, weight = FontWeight.SemiBold) }
                        items(group, key = { it.uri.toString() }) { item ->
                            val on = item.id in selected
                            fun toggle() { selected = if (on) selected - item.id else selected + item.id }
                            val label = item.name
                            Box(
                                Modifier.aspectRatio(1f).background(Ink.Surface).semantics { contentDescription = label }
                                    .combinedClickable(onLongClick = { haptics?.firm(); toggle() }) { if (selected.isEmpty()) open = item.id else toggle() },
                            ) {
                                rememberThumbnail(item, 320)?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = if (on) 0.6f else 1f }, contentScale = ContentScale.Crop) }
                                if (item.isVideo) Txt(DateUtils.formatElapsedTime(item.durationMs / 1000), Modifier.align(Alignment.BottomEnd).padding(6.dp), size = 12.sp, weight = FontWeight.SemiBold, tabular = true)
                                if (selected.isNotEmpty()) Box(
                                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(if (on) Ink.Accent else Color(0x66000000)).border(1.5.dp, Color.White, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) { if (on) Glyph(Icons.Check, tint = Ink.Black, size = 16.dp) }
                            }
                        }
                    }
                }
            }
        }
        val start = items.indexOfFirst { it.id == open }
        if (open != null && start >= 0) key(visit) { Viewer(items, start, { open = null }, onEdit, onEditVideo) { confirm = listOf(it) } }
        confirm?.let { doomed ->
            ConfirmDialog(
                pluralStringResource(R.plurals.delete_title, doomed.size, doomed.size), stringResource(R.string.delete_body), stringResource(R.string.delete),
                onConfirm = {
                    // Step to the neighbour, so the viewer does not close under the finger.
                    if (open != null) open = items.getOrNull(start + 1)?.id ?: items.getOrNull(start - 1)?.id
                    delete(doomed)
                    confirm = null
                }, onDismiss = { confirm = null },
            )
        }
    }
}

@Composable
private fun dayLabel(day: LocalDate): String = when (day) {
    LocalDate.now() -> stringResource(R.string.today)
    LocalDate.now().minusDays(1) -> stringResource(R.string.yesterday)
    else -> DateFormat.getDateInstance(DateFormat.LONG).format(Date.from(day.atStartOfDay(ZoneId.systemDefault()).toInstant()))
}

@Composable
fun ConfirmDialog(title: String, body: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).pointerInput(Unit) { detectTapGestures { onDismiss() } }, contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(32.dp).clip(RoundedCornerShape(24.dp)).background(Ink.Raised).pointerInput(Unit) { detectTapGestures { } }.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Txt(title, size = 18.sp, weight = FontWeight.SemiBold)
            Txt(body, color = Ink.Muted)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(stringResource(R.string.cancel), onDismiss, Modifier.weight(1f))
                PillButton(action, onConfirm, Modifier.weight(1f), primary = true)
            }
        }
    }
}

@Composable
private fun Viewer(items: List<MediaItem>, start: Int, onClose: () -> Unit, onEdit: (Uri) -> Unit, onEditVideo: (Uri) -> Unit, onDelete: (MediaItem) -> Unit) {
    val context = LocalContext.current
    val pager = rememberPagerState(start) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    val item = items.getOrNull(pager.currentPage) ?: return
    BackHandler { if (info) info = false else onClose() }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    Box(Modifier.fillMaxSize().background(Ink.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { items.getOrNull(it)?.uri?.toString() ?: it }) { page ->
            val shown = items.getOrNull(page) ?: return@HorizontalPager
            if (shown.isVideo) VideoPage(shown.uri, active = page == pager.currentPage, chrome && !info) { chrome = !chrome }
            else ZoomablePhoto(shown, { zoomed = it }) { chrome = !chrome }
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.fillMaxWidth().background(Ink.Scrim).windowInsetsPadding(WindowInsets.safeDrawing).height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(Icons.Back, stringResource(R.string.back), onClose)
                Txt(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.takenAt)), Modifier.weight(1f).padding(start = 4.dp), size = 15.sp, weight = FontWeight.Medium, lines = 1)
                IconButton(Icons.Info, stringResource(R.string.info), { info = !info }, active = info)
            }
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxWidth().background(Ink.Scrim)) {
                AnimatedVisibility(info) { InfoSheet(item) }
                Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).height(64.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Icons.Share, stringResource(R.string.share), { share(context, listOf(item)) })
                    IconButton(Icons.Sliders, stringResource(R.string.edit), { if (item.isVideo) onEditVideo(item.uri) else onEdit(item.uri) }, enabled = item.isVideo || item.mime != "image/x-adobe-dng")
                    IconButton(Icons.Trash, stringResource(R.string.delete), { onDelete(item) })
                }
            }
        }
    }
}

@Composable
private fun ZoomablePhoto(item: MediaItem, onZoomed: (Boolean) -> Unit, onTap: () -> Unit) {
    val context = LocalContext.current
    val thumb = rememberThumbnail(item, 320)
    val full by produceState<ImageBitmap?>(null, item.uri) { value = withContext(Dispatchers.IO) { runCatching { decodeSampled(context, item.uri, 2400)?.asImageBitmap() }.getOrNull() } }
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    fun settle(size: androidx.compose.ui.unit.IntSize, s: Float, o: Offset) {
        scale = s.coerceIn(1f, 8f)
        val mx = size.width * (scale - 1f) / 2
        val my = size.height * (scale - 1f) / 2
        shift = Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
        onZoomed(scale > 1.02f)
    }
    val image = full ?: thumb
    Box(
        Modifier.fillMaxSize().pointerInput(item.uri) {
            detectTapGestures(onTap = { onTap() }, onDoubleTap = { at ->
                val from = scale
                val origin = shift
                val to = if (from > 1.2f) 1f else 3f
                val goal = if (to == 1f) Offset.Zero else (Offset(size.width / 2f, size.height / 2f) - at) * (to - 1f)
                scope.launch { Animatable(0f).animateTo(1f) { settle(size, from + (to - from) * value, origin + (goal - origin) * value) } }
            })
        }.pointerInput(item.uri) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    // One finger belongs to the pager until the photo is enlarged.
                    if (event.changes.count { it.pressed } >= 2 || scale > 1.02f) {
                        val z = event.calculateZoom()
                        val c = event.calculateCentroid() - Offset(size.width / 2f, size.height / 2f)
                        val next = (scale * z).coerceIn(1f, 8f)
                        val k = next / scale
                        if (c != Offset.Unspecified) settle(size, next, (shift - c) * k + c + event.calculatePan())
                        event.changes.forEach { if (it.pressed) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Image(image, item.name, Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y }, contentScale = ContentScale.Fit)
    }
}

@Composable
private fun InfoSheet(item: MediaItem) {
    val context = LocalContext.current
    val lines by produceState(emptyList<String>(), item.uri) { value = withContext(Dispatchers.IO) { describe(context, item) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        lines.forEachIndexed { i, line -> Txt(line, size = if (i == 0) 15.sp else 14.sp, weight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal, color = if (i == 0) Ink.Text else Ink.Muted, tabular = true) }
    }
}

private fun describe(context: Context, item: MediaItem): List<String> {
    val out = mutableListOf(item.name)
    val exif = if (item.isVideo) null else runCatching { context.contentResolver.openInputStream(item.uri)?.use { ExifInterface(it) } }.getOrNull()
    if (exif != null) {
        val camera = listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ").trim()
        if (camera.isNotEmpty()) out += camera
        val shot = mutableListOf<String>()
        exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }?.let { shot += "ISO $it" }
        exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let { shot += if (it >= 0.3) String.format(Locale.ROOT, "%.1f s", it) else "1/${(1 / it).roundToInt()} s" }
        exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { shot += String.format(Locale.ROOT, "ƒ%.1f", it) }
        exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { shot += String.format(Locale.ROOT, "%.1f mm", it) }
        if (shot.isNotEmpty()) out += shot.joinToString("  ·  ")
        exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.takeIf { it.startsWith("Look: ") }?.let { out += it.removePrefix("Look: ") }
    }
    val megapixels = item.width.toLong() * item.height / 1_000_000f
    val size = mutableListOf<String>()
    if (item.width > 0) size += "${item.width} × ${item.height}"
    if (!item.isVideo && megapixels >= 1) size += if (megapixels < 10) String.format(Locale.getDefault(), "%.1f MP", megapixels) else "${megapixels.roundToInt()} MP"
    size += Formatter.formatShortFileSize(context, item.bytes)
    out += size.joinToString("  ·  ")
    return out
}
