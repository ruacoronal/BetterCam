package com.bettercam.app.photo

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.bettercam.imaging.GeometryOps
import com.bettercam.imaging.Parallel
import com.bettercam.imaging.Raster
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Largest image the heap can process: source, working copy and scratch, with room to spare. */
val maxPixels: Int by lazy { (Runtime.getRuntime().maxMemory() * 0.55 / 14).toInt().coerceIn(3_000_000, 60_000_000) }

fun Bitmap.toRaster(): Raster {
    val out = Raster(width, height)
    val w = width
    Parallel.rows(height, minRows = 64) { from, to -> getPixels(out.pixels, from * w, w, 0, from, w, to - from) }
    return out
}

fun Raster.toBitmap(): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    out.setPixels(pixels, 0, width, 0, 0, width, height)
    out.setHasAlpha(false)
    return out
}

/** Clockwise turns and mirroring that bring a stored image upright. */
class Orientation(val turns: Int, val flip: Boolean) {
    companion object {
        fun of(exif: ExifInterface): Orientation = Orientation(((exif.rotationDegrees / 90) % 4 + 4) % 4, exif.isFlipped)
    }
}

object Images {
    /** Decodes to sRGB, no larger than [limit] pixels, without applying the EXIF orientation. */
    fun decode(limit: Int = maxPixels, open: () -> InputStream): Raster {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) throw IOException("Not an image")
        var sample = 1
        while (bounds.outWidth.toLong() / sample * (bounds.outHeight / sample) > limit) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        }
        val bitmap = open().use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("Cannot decode image")
        return bitmap.toRaster().also { bitmap.recycle() }
    }

    /** Pixel size as stored, without decoding. */
    fun size(file: File): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not an image")
        return bounds.outWidth to bounds.outHeight
    }

    fun decode(file: File, limit: Int = maxPixels) = decode(limit) { file.inputStream() }

    /** Decodes any picture upright, for the editor. */
    fun decodeUpright(resolver: ContentResolver, uri: Uri, limit: Int = maxPixels): Raster {
        val open = { resolver.openInputStream(uri) ?: throw IOException("Cannot open $uri") }
        val raster = try {
            decode(limit, open)
        } catch (e: IOException) {
            return decodeModern(resolver, uri, limit) ?: throw e
        }
        val o = open().use { Orientation.of(ExifInterface(it)) }
        if (o.turns == 0 && !o.flip) return raster
        return GeometryOps.turn(raster, o.turns, false).let { if (o.flip) GeometryOps.turn(it, 0, true) else it }
    }

    /** ImageDecoder knows formats BitmapFactory may not, and applies the orientation itself. */
    private fun decodeModern(resolver: ContentResolver, uri: Uri, limit: Int): Raster? {
        if (Build.VERSION.SDK_INT < 28) return null
        return runCatching {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                var sample = 1
                while (info.size.width.toLong() / sample * (info.size.height / sample) > limit) sample *= 2
                decoder.setTargetSampleSize(sample)
            }
            bitmap.copy(Bitmap.Config.ARGB_8888, false).toRaster()
        }.getOrNull()
    }

    private val COPIED_TAGS = arrayOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_DIGITAL_ZOOM_RATIO, ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
    )

    /** Carries the shooting data over to a newly encoded JPEG. */
    fun copyExif(source: ExifInterface?, target: File, orientation: Int = ExifInterface.ORIENTATION_NORMAL, description: String? = null) {
        val out = ExifInterface(target)
        if (source != null) for (tag in COPIED_TAGS) source.getAttribute(tag)?.let { out.setAttribute(tag, it) }
        out.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        out.setAttribute(ExifInterface.TAG_SOFTWARE, "BetterCam")
        if (description != null) out.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, description)
        out.saveAttributes()
    }
}
