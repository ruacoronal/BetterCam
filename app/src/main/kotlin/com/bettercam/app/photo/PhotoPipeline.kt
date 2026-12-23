package com.bettercam.app.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.bettercam.app.camera.ShotFile
import com.bettercam.app.data.LookStore
import com.bettercam.app.media.MediaRepository
import com.bettercam.imaging.BurstMerger
import com.bettercam.imaging.ColorRecipe
import com.bettercam.imaging.DetailRecipe
import com.bettercam.imaging.Dng
import com.bettercam.imaging.EditEngine
import com.bettercam.imaging.EditRecipe
import com.bettercam.imaging.GeometryOps
import com.bettercam.imaging.Likeness
import com.bettercam.imaging.Look
import com.bettercam.imaging.PhotoFrame
import com.bettercam.imaging.PortraitRecipe
import com.bettercam.imaging.Raster
import com.bettercam.imaging.RawDeveloper
import com.bettercam.imaging.lumaPlane
import com.bettercam.imaging.meanLuma
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ShotKind { SINGLE, HDR, NIGHT, PORTRAIT }

class ShotJob(
    val shots: List<ShotFile>,
    val kind: ShotKind,
    val takenAt: Long,
    val aspect: Float,
    val mirror: Boolean,
    val look: Look?,
    val intensity: Float,
    val style: ColorRecipe,
    val aperture: Float,
    /** Stops the burst was underexposed by; given back during tone mapping. */
    val stops: Float,
    val quality: Int,
    val finish: FinishChoice = FinishChoice(),
)

/** What the user wants done, or left alone, beyond colour. */
class FinishChoice(
    val natural: Boolean = true,
    val developRaw: Boolean = false,
    val keepRaw: Boolean = false,
    val sharpness: Float = 0f,
    val denoise: Float = 0f,
    val frame: PhotoFrame = PhotoFrame.NONE,
    val caption: Boolean = false,
    val keepOriginal: Boolean = false,
)

/** Lightness and warmth from the live style pad, expressed as an ordinary colour recipe. */
fun styleRecipe(tone: Float, warmth: Float, contrast: Float = 0f, saturation: Float = 0f): ColorRecipe =
    if (tone == 0f && warmth == 0f && contrast == 0f && saturation == 0f) ColorRecipe.NEUTRAL
    else ColorRecipe(brightness = tone * 0.35f, contrast = contrast * 0.5f - tone * 0.28f, warmth = warmth * 0.55f, saturation = saturation * 0.5f)

/**
 * Develops pictures one after another in the background, so the shutter is free again immediately.
 * Everything waits on disk rather than in memory.
 */
class PhotoPipeline(private val context: Context, private val media: MediaRepository, private val looks: LookStore, scope: CoroutineScope) {
    private val queue = Channel<ShotJob>(Channel.UNLIMITED)
    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending.asStateFlow()
    private val _failures = MutableSharedFlow<Throwable>(extraBufferCapacity = 4)
    val failures: SharedFlow<Throwable> = _failures.asSharedFlow()
    private val segmenter by lazy { SubjectMask(live = false) }

    /** Private scratch space for frames that are not developed yet. */
    val inbox: File = File(context.cacheDir, "inbox")

    init {
        // Leftovers of a killed process: their settings are lost, but the photos need not be.
        val orphans = inbox.listFiles { f -> f.name.endsWith(".jpg") && f.length() > 0 }?.sortedBy { it.lastModified() }.orEmpty()
        inbox.mkdirs()
        scope.launch(Dispatchers.Default) {
            for (file in orphans) {
                runCatching { media.saveImage(media.fileName("IMG", "jpg"), "image/jpeg", file.lastModified()) { out -> file.inputStream().use { it.copyTo(out) } } }
                file.delete()
            }
            for (job in queue) {
                try {
                    develop(job)
                } catch (e: OutOfMemoryError) {
                    Log.e(TAG, "Out of memory, saving the plain frame", e)
                    runCatching { savePlain(job, job.shots.first()) }.onFailure { _failures.tryEmit(it) }
                } catch (e: Exception) {
                    Log.e(TAG, "Developing failed, saving the plain frame", e)
                    runCatching { savePlain(job, job.shots.first()) }.onFailure { _failures.tryEmit(it) }
                } finally {
                    job.shots.forEach { it.file.delete(); it.raw?.delete() }
                    _pending.update { it - 1 }
                }
            }
        }
    }

    fun submit(job: ShotJob) {
        _pending.update { it + 1 }
        queue.trySend(job)
    }

    private suspend fun develop(job: ShotJob): Uri {
        val first = job.shots.first()
        val name = media.fileName(if (job.kind == ShotKind.SINGLE) "IMG" else job.kind.name, "jpg")
        val finish = job.finish
        if (finish.keepRaw) first.raw?.let { raw ->
            media.saveImage(name.replace(".jpg", ".dng"), "image/x-adobe-dng", job.takenAt) { out -> raw.inputStream().use { it.copyTo(out) } }
        }
        val hasLook = job.look != null && job.intensity > 0f && (!job.look.color.isNeutral || job.look.cube != null || job.look.detail != DetailRecipe())
        val exif = ExifInterface(first.file)
        stampZone(exif, job.takenAt)
        val (width, height) = Images.size(first.file)
        val fits = kotlin.math.abs(maxOf(width, height).toFloat() / minOf(width, height) - job.aspect) < 0.02f
        val altered = hasLook || !job.style.isNeutral || finish.frame != PhotoFrame.NONE || job.kind == ShotKind.PORTRAIT
        val raw = if (finish.developRaw && job.shots.size == 1) fromRaw(first) else null
        if (raw == null && job.kind == ShotKind.SINGLE && !altered && finish.sharpness == 0f && finish.denoise == 0f && !job.mirror && fits) return savePlain(job, first)
        if (finish.keepOriginal && altered) savePlain(job, first)

        var image = raw ?: if (job.shots.size > 1) merge(job) else Images.decode(first.file)
        image = cropToAspect(image, job.aspect)
        var rotation = if (raw != null) 0 else first.rotation
        // Paper, light leaks and faces all have a top and a bottom.
        if (job.kind == ShotKind.PORTRAIT || finish.frame != PhotoFrame.NONE || (job.look?.detail?.leak ?: 0f) > 0f) {
            image = GeometryOps.turn(image, rotation / 90, false)
            rotation = 0
        }
        // Mirrored as seen, not as stored: a sideways sensor image flips top to bottom.
        if (job.mirror) image = GeometryOps.turn(image, if (rotation % 180 == 0) 0 else 2, true)
        val mask = if (job.kind == ShotKind.PORTRAIT) segmenter.findFine(shrink(image, 1600)) else null
        val merged = job.shots.size > 1
        val recipe = EditRecipe(
            color = job.style,
            detail = DetailRecipe(noise = finish.denoise, sharpness = finish.sharpness) + when {
                finish.natural -> DetailRecipe()
                job.kind == ShotKind.NIGHT -> DetailRecipe(noise = if (job.shots.size >= 6) 0.18f else 0.35f, sharpness = 0.2f)
                merged -> DetailRecipe(sharpness = 0.15f)
                else -> DetailRecipe()
            },
            lookIntensity = job.intensity,
            portrait = if (mask != null) PortraitRecipe(job.aperture) else null,
            frame = finish.frame,
        )
        val done = EditEngine.render(image, recipe, job.look, looks.cube(job.look), mask)
        return save(done, name, job.takenAt, job.quality, exif, rotation, job.look?.name.takeIf { hasLook }, finish.frame, finish.caption)
    }

    /**
     * Develops the sensor data next to [shot], upright and framed like the phone's own picture of the same moment.
     * That picture is also the judge: if ours shows something else or has other colours, null is returned and it is used instead.
     */
    private fun fromRaw(shot: ShotFile): Raster? {
        val file = shot.raw ?: return null
        // Far-zoomed pictures would lose too much resolution, and ultra-wide ones need the phone's lens correction.
        if (shot.zoom < 0.98f || shot.zoom > 1.7f) return null
        return try {
            val judge = Images.decode(shot.file, 400_000).let { GeometryOps.turn(it, shot.rotation / 90, false) }
            val sensor = Dng.read(file, maxPixels)
            val iso = ExifInterface(shot.file).getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 400)
            val full = RawDeveloper.develop(sensor, judge.meanLuma(), (0.5f + iso / 3200f).coerceAtMost(1f))
            val small = shrink(full, 700)
            val ratio = judge.width.toFloat() / judge.height
            fun framed(r: Raster, turns: Int): Raster {
                val t = GeometryOps.turn(r, turns, false)
                val fit = minOf(t.width.toFloat(), t.height * ratio) / shot.zoom.coerceAtLeast(1f)
                val w = fit.toInt()
                val h = (fit / ratio).toInt()
                return GeometryOps.crop(t, (t.width - w) / 2, (t.height - h) / 2, w, h)
            }
            val told = sensor.rotation / 90
            val turns = (listOf(told) + (0..3).filter { it != told }).firstOrNull { Likeness.structure(framed(small, it), judge) > 0.8f }
            if (turns == null || Likeness.colour(framed(small, turns), judge) > 0.12f) {
                Log.w(TAG, "The developed RAW does not match the camera's picture; keeping the latter")
                null
            } else framed(full, turns)
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Not enough memory to develop RAW")
            null
        } catch (e: Exception) {
            Log.w(TAG, "Cannot develop RAW", e)
            null
        }
    }

    private fun merge(job: ShotJob): Raster {
        // Each pixel costs 7 bytes of running average on top of the decoded frame.
        val limit = (maxPixels * 14L / 16).toInt()
        val candidates = job.shots.take(3).map { Images.decode(it.file, 400_000).lumaPlane(640) }
        val order = job.shots.toMutableList()
        val reference = order.removeAt(BurstMerger.sharpest(candidates))
        val merger = BurstMerger(Images.decode(reference.file, limit))
        for (shot in order.take(BurstMerger.MAX_FRAMES - 1)) merger.add(Images.decode(shot.file, limit))
        val frame = merger.result()
        val back = Math.pow(2.0, job.stops.toDouble()).toFloat()
        // The more frames, the less noise there is to amplify.
        val gain = if (job.kind == ShotKind.NIGHT) frame.autoGain(0.085f, 1.6f * kotlin.math.sqrt(frame.frames.toFloat())) else back
        return frame.toneMap(gain)
    }

    private fun cropToAspect(image: Raster, aspect: Float): Raster {
        val long = maxOf(image.width, image.height)
        val short = minOf(image.width, image.height)
        val now = long.toFloat() / short
        if (kotlin.math.abs(now - aspect) < 0.02f) return image
        val newLong = if (now > aspect) (short * aspect).toInt() else long
        val newShort = if (now > aspect) short else (long / aspect).toInt()
        val w = if (image.width >= image.height) newLong else newShort
        val h = if (image.width >= image.height) newShort else newLong
        return GeometryOps.crop(image, (image.width - w) / 2, (image.height - h) / 2, w, h)
    }

    private fun shrink(image: Raster, longSide: Int): Raster {
        val k = longSide.toFloat() / maxOf(image.width, image.height)
        return if (k >= 1f) image else GeometryOps.resize(image, (image.width * k).toInt(), (image.height * k).toInt())
    }

    /** Without a time zone, Android's gallery index guesses one and can be off by a quarter of an hour or more. */
    private fun stampZone(exif: ExifInterface, takenAt: Long): Boolean {
        if (exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL) != null) return false
        val zone = SimpleDateFormat("XXX", Locale.US).format(Date(takenAt)).replace("Z", "+00:00")
        for (tag in listOf(ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED)) exif.setAttribute(tag, zone)
        return true
    }

    /** The camera's own JPEG: only the metadata is touched. */
    private suspend fun savePlain(job: ShotJob, shot: ShotFile): Uri {
        val exif = ExifInterface(shot.file)
        val wanted = orientationTag(shot.rotation)
        if (stampZone(exif, job.takenAt) || exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) != wanted) {
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, wanted.toString())
            exif.saveAttributes()
        }
        return media.saveImage(media.fileName("IMG", "jpg"), "image/jpeg", job.takenAt) { out -> shot.file.inputStream().use { it.copyTo(out) } }
    }

    suspend fun save(image: Raster, name: String, takenAt: Long, quality: Int, exif: ExifInterface?, rotation: Int, look: String?, frame: PhotoFrame = PhotoFrame.NONE, caption: Boolean = false): Uri {
        val temp = File.createTempFile("develop", ".tmp", context.cacheDir)
        try {
            var bitmap = image.toBitmap()
            if (caption && frame != PhotoFrame.NONE && frame != PhotoFrame.BORDER && frame != PhotoFrame.FILM) bitmap = writeDate(bitmap, frame, takenAt)
            temp.outputStream().buffered().use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            bitmap.recycle()
            Images.copyExif(exif, temp, orientationTag(rotation), look?.let { "Look: $it" })
            return media.saveImage(name, "image/jpeg", takenAt) { out -> temp.inputStream().use { it.copyTo(out) } }
        } finally {
            temp.delete()
        }
    }

    /** The date, as if written on the paper with a pen. */
    private fun writeDate(source: Bitmap, frame: PhotoFrame, takenAt: Long): Bitmap {
        val bitmap = if (source.isMutable) source else source.copy(Bitmap.Config.ARGB_8888, true).also { source.recycle() }
        val picture = bitmap.width / (1f + 2 * frame.side)
        val (centre, height) = frame.caption(bitmap.height.toFloat(), picture)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("cursive", Typeface.NORMAL)
            textSize = height * bitmap.height
            textAlign = Paint.Align.CENTER
            color = if (frame.paper < 0x808080) 0xE6F2EEE4.toInt() else 0xE62B2D38.toInt()
        }
        val text = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(Date(takenAt))
        val widest = bitmap.width * 0.86f
        paint.measureText(text).let { if (it > widest) paint.textSize *= widest / it }
        Canvas(bitmap).drawText(text, bitmap.width / 2f, centre * bitmap.height - (paint.ascent() + paint.descent()) / 2, paint)
        return bitmap
    }

    private fun orientationTag(degrees: Int) = when (((degrees % 360) + 360) % 360) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    private companion object { const val TAG = "PhotoPipeline" }
}
