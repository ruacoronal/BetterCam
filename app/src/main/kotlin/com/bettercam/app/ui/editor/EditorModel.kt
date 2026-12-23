package com.bettercam.app.ui.editor

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bettercam.app.app
import com.bettercam.app.photo.Images
import com.bettercam.app.photo.SubjectMask
import com.bettercam.app.photo.toBitmap
import com.bettercam.imaging.AutoEnhance
import com.bettercam.imaging.EditEngine
import com.bettercam.imaging.EditRecipe
import com.bettercam.imaging.Geometry
import com.bettercam.imaging.GeometryOps
import com.bettercam.imaging.Histogram
import com.bettercam.imaging.Look
import com.bettercam.imaging.Looks
import com.bettercam.imaging.Plane
import com.bettercam.imaging.PortraitRecipe
import com.bettercam.imaging.Raster
import com.bettercam.imaging.bakeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SubjectState { UNKNOWN, SEARCHING, FOUND, NONE }

/** Holds one editing session. The original file is never written to. */
class EditorModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app
    private var uri: Uri? = null
    private var fine: Raster? = null
    private var coarse: Raster? = null
    private var mask: Plane? = null
    private val requests = Channel<Boolean>(Channel.CONFLATED)

    var recipe by mutableStateOf(EditRecipe())
        private set
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    var original by mutableStateOf<ImageBitmap?>(null)
        private set
    var histogram by mutableStateOf<Histogram?>(null)
        private set
    var thumbs by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
        private set
    var failed by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var subject by mutableStateOf(SubjectState.UNKNOWN)
        private set

    /** Width over height of the upright source. */
    var sourceRatio by mutableStateOf(1f)
        private set

    private val past = mutableStateListOf(EditRecipe())
    private var cursor by mutableStateOf(0)
    val canUndo get() = cursor > 0
    val canRedo get() = cursor < past.lastIndex
    val changed get() = !recipe.isNeutral

    /** While cropping, the whole frame stays visible and only the overlay shows the crop. */
    private var cropping = false

    init {
        viewModelScope.launch {
            for (final in requests) render(final)
        }
    }

    fun open(source: Uri) {
        if (uri == source) return
        uri = source
        viewModelScope.launch {
            try {
                val big = withContext(Dispatchers.Default) {
                    val r = Images.decodeUpright(app.contentResolver, source, 6_000_000)
                    val k = 1600f / maxOf(r.width, r.height)
                    if (k < 1f) GeometryOps.resize(r, (r.width * k).toInt(), (r.height * k).toInt()) else r
                }
                fine = big
                coarse = withContext(Dispatchers.Default) {
                    val k = 760f / maxOf(big.width, big.height)
                    if (k < 1f) GeometryOps.resize(big, (big.width * k).toInt(), (big.height * k).toInt()) else big
                }
                sourceRatio = big.width.toFloat() / big.height
                original = withContext(Dispatchers.Default) { big.toBitmap().asImageBitmap() }
                requests.trySend(true)
                refreshThumbs()
            } catch (e: Exception) {
                Log.e(TAG, "Cannot open $source", e)
                failed = true
            }
        }
    }

    private suspend fun render(final: Boolean) {
        val source = (if (final) fine else coarse) ?: return
        val r = if (cropping) recipe.copy(geometry = recipe.geometry.copy(left = 0f, top = 0f, right = 1f, bottom = 1f), frame = com.bettercam.imaging.PhotoFrame.NONE) else recipe
        val look = app.looks.byId(r.lookId)
        val (bitmap, stats) = withContext(Dispatchers.Default) {
            val out = EditEngine.render(source, r, look, app.looks.cube(look), mask)
            out.toBitmap().asImageBitmap() to Histogram.of(out, 3)
        }
        image = bitmap
        histogram = stats
    }

    private fun refreshThumbs() = viewModelScope.launch {
        val source = coarse ?: return@launch
        thumbs = withContext(Dispatchers.Default) {
            val side = minOf(source.width, source.height)
            val tile = GeometryOps.resize(GeometryOps.crop(source, (source.width - side) / 2, (source.height - side) / 2, side, side), 140, 140)
            (Looks.all + app.looks.customLooks.value).associate { look ->
                val t = tile.copy()
                bakeColor(com.bettercam.imaging.ColorRecipe.NEUTRAL, look, 1f, app.looks.cube(look)).apply(t)
                look.id to t.toBitmap().asImageBitmap()
            }
        }
    }

    /** Live change while a control moves. Call [commit] when it comes to rest. */
    fun change(block: (EditRecipe) -> EditRecipe) {
        val next = block(recipe)
        if (next == recipe) return
        recipe = next
        requests.trySend(false)
    }

    fun commit() {
        requests.trySend(true)
        if (past[cursor] == recipe) return
        while (past.lastIndex > cursor) past.removeAt(past.lastIndex)
        past += recipe
        if (past.size > 60) past.removeAt(0)
        cursor = past.lastIndex
    }

    fun apply(block: (EditRecipe) -> EditRecipe) { change(block); commit() }

    fun undo() { if (canUndo) { cursor--; recipe = past[cursor]; requests.trySend(true) } }
    fun redo() { if (canRedo) { cursor++; recipe = past[cursor]; requests.trySend(true) } }

    fun setCropping(on: Boolean) {
        if (cropping == on) return
        cropping = on
        requests.trySend(true)
    }

    fun enhance() {
        val source = coarse ?: return
        viewModelScope.launch {
            val (color, detail) = withContext(Dispatchers.Default) { AutoEnhance.suggest(source) }
            apply { r ->
                r.copy(
                    color = r.color.copy(exposure = color.exposure, contrast = color.contrast, blackPoint = color.blackPoint, vibrance = color.vibrance, warmth = color.warmth),
                    detail = r.detail.copy(highlights = detail.highlights, shadows = detail.shadows, clarity = detail.clarity, sharpness = detail.sharpness),
                )
            }
        }
    }

    fun setPortrait(p: PortraitRecipe?) {
        change { it.copy(portrait = p) }
        if (p != null && subject == SubjectState.UNKNOWN) findSubject()
    }

    private fun findSubject() {
        val source = fine ?: return
        subject = SubjectState.SEARCHING
        viewModelScope.launch {
            mask = withContext(Dispatchers.IO) { SubjectMask(live = false).let { m -> try { m.findFine(source) } finally { m.close() } } }
            subject = if (mask != null) SubjectState.FOUND else SubjectState.NONE
            if (mask == null) change { it.copy(portrait = null) }
            commit()
        }
    }

    fun saveLook(name: String) = viewModelScope.launch {
        val look = app.looks.byId(recipe.lookId)
        val lut = withContext(Dispatchers.Default) { bakeColor(recipe.color, look, recipe.lookIntensity, app.looks.cube(look)) }
        val detail = if (look == null) recipe.detail else recipe.detail + look.detail.scaled(recipe.lookIntensity)
        app.looks.save(name, lut, detail)
        refreshThumbs()
    }

    fun deleteLook(look: Look) {
        if (recipe.lookId == look.id) apply { it.copy(lookId = null, lookIntensity = 1f) }
        app.looks.delete(look)
    }

    /** Renders at full size into a new file. [onDone] gets null if that failed. */
    fun save(onDone: (Uri?) -> Unit) {
        val source = uri ?: return
        if (saving) return
        saving = true
        viewModelScope.launch {
            val saved = withContext(Dispatchers.Default) {
                var limit = com.bettercam.app.photo.maxPixels
                repeat(3) {
                    try {
                        val full = Images.decodeUpright(app.contentResolver, source, limit)
                        val look = app.looks.byId(recipe.lookId)
                        val out = EditEngine.render(full, recipe, look, app.looks.cube(look), mask)
                        val exif = runCatching { app.contentResolver.openInputStream(source)?.use { ExifInterface(it) } }.getOrNull()
                        return@withContext app.pipeline.save(out, app.media.fileName("EDIT", "jpg"), System.currentTimeMillis(), app.settings.value.jpegQuality, exif, 0, look?.name)
                    } catch (e: OutOfMemoryError) {
                        Log.w(TAG, "Not enough memory at $limit pixels", e)
                        limit /= 2
                    } catch (e: Exception) {
                        Log.e(TAG, "Saving failed", e)
                        return@withContext null
                    }
                }
                null
            }
            saving = false
            onDone(saved)
        }
    }

    fun resetGeometry() = apply { it.copy(geometry = Geometry.IDENTITY) }

    private companion object { const val TAG = "EditorModel" }
}
