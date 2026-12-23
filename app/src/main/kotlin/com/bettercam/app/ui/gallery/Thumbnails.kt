package com.bettercam.app.ui.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.exifinterface.media.ExifInterface
import com.bettercam.app.media.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).toInt()) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

/** Few at a time, so flinging through a large library stays smooth. */
@OptIn(ExperimentalCoroutinesApi::class)
private val loader = Dispatchers.IO.limitedParallelism(4)

@Composable
fun rememberThumbnail(item: MediaItem?, size: Int): ImageBitmap? {
    val context = LocalContext.current
    val key = item?.let { "${it.uri}@$size@${it.bytes}" }
    val image by produceState(key?.let { cache[it] }?.asImageBitmap(), key) {
        if (item == null || key == null) { value = null; return@produceState }
        value = cache[key]?.asImageBitmap() ?: withContext(loader) { load(context, item, size) }?.also { cache.put(key, it) }?.asImageBitmap() ?: value
    }
    return image
}

private fun load(context: Context, item: MediaItem, size: Int): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= 29) context.contentResolver.loadThumbnail(item.uri, Size(size, size), null)
    else if (item.isVideo) MediaMetadataRetriever().let { r ->
        try { r.setDataSource(context, item.uri); r.getFrameAtTime(0) } finally { r.release() }
    } else decodeSampled(context, item.uri, size)
}.getOrNull() ?: runCatching { if (item.isVideo) null else decodeSampled(context, item.uri, size) }.getOrNull()

/** Upright bitmap whose longer side is at least [size] pixels, where the source allows it. */
fun decodeSampled(context: Context, uri: Uri, size: Int): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
    val bitmap = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val exif = resolver.openInputStream(uri)?.use { ExifInterface(it) } ?: return bitmap
    if (exif.rotationDegrees == 0 && !exif.isFlipped) return bitmap
    val m = Matrix().apply {
        postRotate(exif.rotationDegrees.toFloat())
        if (exif.isFlipped) postScale(-1f, 1f)
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
}
