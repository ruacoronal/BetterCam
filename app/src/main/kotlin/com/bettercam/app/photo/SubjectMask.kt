package com.bettercam.app.photo

import android.graphics.Bitmap
import com.bettercam.imaging.GeometryOps
import com.bettercam.imaging.Plane
import com.bettercam.imaging.Raster
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.util.concurrent.TimeUnit

/** People segmentation. The model ships inside the APK, so it works offline and without Google Play. */
class SubjectMask(live: Boolean) {
    private val segmenter: Segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(if (live) SelfieSegmenterOptions.STREAM_MODE else SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build(),
    )

    /** Blocks; call from a worker thread. Null when no person covers a useful part of the image. */
    fun find(upright: Raster): Plane? {
        val bitmap: Bitmap = upright.toBitmap()
        return try {
            val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(bitmap, 0)), 10, TimeUnit.SECONDS)
            val floats = mask.buffer.asFloatBuffer()
            val plane = Plane(mask.width, mask.height)
            floats.rewind()
            floats.get(plane.data)
            plane.takeIf { p -> p.data.count { it > 0.6f } > p.data.size * 0.015f }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * The network sees 256 pixels whatever it is given. A second look at just the person spends all of them on the outline.
     */
    fun findFine(upright: Raster): Plane? {
        val rough = find(upright) ?: return null
        var l = 1f; var t = 1f; var r = 0f; var b = 0f
        for (y in 0 until rough.height) for (x in 0 until rough.width) if (rough[x, y] > 0.35f) {
            l = minOf(l, x / rough.width.toFloat()); r = maxOf(r, (x + 1f) / rough.width)
            t = minOf(t, y / rough.height.toFloat()); b = maxOf(b, (y + 1f) / rough.height)
        }
        val margin = 0.12f * maxOf(r - l, b - t)
        val x0 = ((l - margin).coerceAtLeast(0f) * upright.width).toInt()
        val y0 = ((t - margin).coerceAtLeast(0f) * upright.height).toInt()
        val x1 = ((r + margin).coerceAtMost(1f) * upright.width).toInt()
        val y1 = ((b + margin).coerceAtMost(1f) * upright.height).toInt()
        val w = x1 - x0
        val h = y1 - y0
        if (w < 64 || h < 64 || w.toFloat() * h > 0.8f * upright.width * upright.height) return rough
        val near = find(GeometryOps.crop(upright, x0, y0, w, h)) ?: return rough
        val k = 640f / maxOf(upright.width, upright.height)
        val out = Plane((upright.width * k).toInt().coerceAtLeast(1), (upright.height * k).toInt().coerceAtLeast(1))
        for (y in 0 until out.height) for (x in 0 until out.width) {
            val u = (x + 0.5f) / out.width
            val v = (y + 0.5f) / out.height
            val cu = (u * upright.width - x0) / w
            val cv = (v * upright.height - y0) / h
            // Faded towards the border of the second look, except where that is the border of the picture.
            fun side(d: Float, open: Boolean) = if (open) 1f else (d / 0.06f).coerceIn(0f, 1f)
            val share = if (cu !in 0f..1f || cv !in 0f..1f) 0f
            else minOf(side(cu, x0 == 0), side(1 - cu, x1 >= upright.width - 1), side(cv, y0 == 0), side(1 - cv, y1 >= upright.height - 1))
            val far = rough.sample(u, v)
            out[x, y] = if (share == 0f) far else far + (near.sample(cu, cv) - far) * share
        }
        return out
    }

    fun close() = segmenter.close()
}
