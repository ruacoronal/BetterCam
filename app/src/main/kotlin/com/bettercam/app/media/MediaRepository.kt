package com.bettercam.app.media

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class MediaItem(
    val uri: Uri,
    val id: Long,
    val isVideo: Boolean,
    val takenAt: Long,
    val name: String,
    val mime: String,
    val width: Int,
    val height: Int,
    val bytes: Long,
    val durationMs: Long,
)

/** Saves to and lists DCIM/BetterCam. Since Android 10 this needs no storage permission at all. */
class MediaRepository(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    fun fileName(prefix: String, extension: String): String =
        "${prefix}_${SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())}.$extension"

    suspend fun saveImage(name: String, mime: String, takenAt: Long, write: (OutputStream) -> Unit): Uri =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 29) {
                val uri = resolver.insert(imageCollection(), imageValues(name, mime, takenAt, pending = true))
                    ?: throw IOException("MediaStore refused the file")
                try {
                    (resolver.openOutputStream(uri, "w") ?: throw IOException("No output stream")).use(write)
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    uri
                } catch (e: Throwable) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            } else {
                val file = File(legacyFolder(), name)
                file.outputStream().use(write)
                scan(file, mime)
            }
        }

    fun videoValues(name: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE)
        else @Suppress("DEPRECATION") put(MediaStore.MediaColumns.DATA, File(legacyFolder(), name).path)
    }

    /** Publishes a finished video that was written to app storage. */
    suspend fun importVideo(source: File, name: String): Uri = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = videoValues(name).apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }
            val uri = resolver.insert(videoCollection(), values) ?: throw IOException("MediaStore refused the file")
            try {
                (resolver.openOutputStream(uri, "w") ?: throw IOException("No output stream")).use { out ->
                    source.inputStream().use { it.copyTo(out) }
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                uri
            } catch (e: Throwable) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val file = File(legacyFolder(), name)
            source.copyTo(file, overwrite = true)
            scan(file, "video/mp4")
        }
    }

    private fun imageValues(name: String, mime: String, takenAt: Long, pending: Boolean) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.Images.Media.DATE_TAKEN, takenAt)
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE)
            put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0)
        }
    }

    /** Newest first; emits again whenever the store changes. */
    fun observe(): Flow<List<MediaItem>> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate().map { list() }.flowOn(Dispatchers.IO)

    private fun list(): List<MediaItem> = try {
        (query(imageCollection(), false) + query(videoCollection(), true)).sortedByDescending { it.takenAt }
    } catch (e: SecurityException) {
        emptyList()
    }

    private fun query(collection: Uri, video: Boolean): List<MediaItem> {
        val columns = mutableListOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, "datetaken",
        )
        if (video) columns += "duration"
        val (where, args) = if (Build.VERSION.SDK_INT >= 29) {
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("$RELATIVE%")
        } else {
            @Suppress("DEPRECATION")
            "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("${legacyFolder().path}/%")
        }
        val items = ArrayList<MediaItem>()
        resolver.query(collection, columns.toTypedArray(), where, args, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val taken = c.getLong(7)
                items += MediaItem(
                    uri = ContentUris.withAppendedId(collection, id), id = id, isVideo = video,
                    takenAt = if (taken > 0) taken else c.getLong(6) * 1000,
                    name = c.getString(1).orEmpty(), mime = c.getString(2) ?: if (video) "video/mp4" else "image/jpeg",
                    width = c.getInt(3), height = c.getInt(4), bytes = c.getLong(5),
                    durationMs = if (video) c.getLong(8) else 0,
                )
            }
        }
        return items
    }

    /**
     * Deletes files this app owns right away. For others (say, after a reinstall) it returns a system
     * dialog to launch; null means everything is gone.
     */
    suspend fun delete(items: List<MediaItem>): PendingIntent? = withContext(Dispatchers.IO) {
        val refused = items.filter {
            try {
                resolver.delete(it.uri, null, null)
                false
            } catch (e: SecurityException) {
                true
            }
        }
        if (refused.isEmpty() || Build.VERSION.SDK_INT < 30) null
        else MediaStore.createDeleteRequest(resolver, refused.map { it.uri })
    }

    private suspend fun scan(file: File, mime: String): Uri = kotlinx.coroutines.suspendCancellableCoroutine { next ->
        MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(mime)) { _, uri ->
            next.resumeWith(Result.success(uri ?: Uri.fromFile(file)))
        }
    }

    private fun legacyFolder(): File {
        @Suppress("DEPRECATION")
        val dcim = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        return File(dcim, FOLDER).apply { mkdirs() }
    }

    private fun imageCollection(): Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    fun videoCollection(): Uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    private companion object {
        const val FOLDER = "BetterCam"
        const val RELATIVE = "DCIM/$FOLDER/"
    }
}
