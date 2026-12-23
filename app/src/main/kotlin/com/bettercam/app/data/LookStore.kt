package com.bettercam.app.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import com.bettercam.imaging.CubeFile
import com.bettercam.imaging.DetailRecipe
import com.bettercam.imaging.Look
import com.bettercam.imaging.LookCategory
import com.bettercam.imaging.Looks
import com.bettercam.imaging.Lut3D
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

/** Built-in looks plus the user's own: saved edits and imported .cube files. */
class LookStore(context: Context) {
    private val prefs = context.getSharedPreferences("looks", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "luts")
    private val cubes = ConcurrentHashMap<String, Lut3D>()
    private val custom = MutableStateFlow(load())
    val customLooks: StateFlow<List<Look>> = custom.asStateFlow()

    fun byId(id: String?): Look? = Looks.byId(id) ?: custom.value.firstOrNull { it.id == id }

    /** The table of an imported look. Reads a file on first use. */
    fun cube(look: Look?): Lut3D? {
        val name = look?.cube ?: return null
        return cubes[name] ?: runCatching {
            File(folder, name).useLines { CubeFile.parse(it) }.also { cubes[name] = it }
        }.getOrNull()
    }

    /** Keeps a finished edit as a look. It is stored as a table, so it can also be exported as .cube. */
    suspend fun save(name: String, lut: Lut3D, detail: DetailRecipe): Look = withContext(Dispatchers.IO) {
        val title = name.trim().take(24).ifEmpty { "Look" }
        val id = "cube-${UUID.randomUUID()}"
        // A bare identity table has 2 nodes per axis; other apps expect a regular size.
        val table = if (lut.size < 17) Lut3D.bake(17) { lut.sample(it) } else lut
        folder.mkdirs()
        val file = File(folder, "$id.cube")
        file.bufferedWriter().use { CubeFile.write(table, title, it) }
        cubes[file.name] = table
        Look(id, title, LookCategory.CUSTOM, detail = detail, cube = file.name).also { store(custom.value + it) }
    }

    suspend fun export(look: Look, resolver: ContentResolver, target: Uri) = withContext(Dispatchers.IO) {
        val name = look.cube ?: return@withContext
        resolver.openOutputStream(target, "w")?.use { out -> File(folder, name).inputStream().use { it.copyTo(out) } }
    }

    /** @throws CubeFile.FormatException if the file is not a usable 3D LUT. */
    suspend fun import(resolver: ContentResolver, uri: Uri): Look = withContext(Dispatchers.IO) {
        val title = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty().substringBeforeLast('.').ifBlank { "LUT" }
        val lut = resolver.openInputStream(uri)?.bufferedReader()?.useLines { lines ->
            // 65^3 entries is the largest valid cube; anything longer is not one.
            CubeFile.parse(lines.take(300_000))
        } ?: throw CubeFile.FormatException("Unreadable file")
        val id = "cube-${UUID.randomUUID()}"
        folder.mkdirs()
        val file = File(folder, "$id.cube")
        file.bufferedWriter().use { CubeFile.write(lut, title, it) }
        cubes[file.name] = lut
        val look = Look(id, title.take(24), LookCategory.CUSTOM, cube = file.name)
        store(custom.value + look)
        look
    }

    fun delete(look: Look) {
        look.cube?.let {
            cubes.remove(it)
            File(folder, it).delete()
        }
        store(custom.value.filter { it.id != look.id })
    }

    private fun store(looks: List<Look>) {
        custom.value = looks
        prefs.edit { putString("custom", json.encodeToString(ListSerializer(Look.serializer()), looks)) }
    }

    private fun load(): List<Look> = prefs.getString("custom", null)?.let {
        runCatching { json.decodeFromString(ListSerializer(Look.serializer()), it) }.getOrNull()
    }.orEmpty()
}
