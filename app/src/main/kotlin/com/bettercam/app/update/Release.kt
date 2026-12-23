package com.bettercam.app.update

import com.bettercam.app.data.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The parts of a GitHub release that matter here. */
@Serializable
data class Release(@SerialName("tag_name") val tag: String, val body: String? = null, val assets: List<Asset> = emptyList()) {
    val version get() = tag.removePrefix("v")

    /** The smallest APK that runs on this phone: the one for its best CPU type, else the universal one. */
    fun apkFor(abis: List<String>): Asset? {
        val apks = assets.filter { it.name.endsWith(".apk") }
        return abis.firstNotNullOfOrNull { abi -> apks.firstOrNull { "-$abi" in it.name } } ?: apks.firstOrNull { "universal" in it.name }
    }

    companion object {
        fun parse(text: String): Release = json.decodeFromString(serializer(), text)

        /** Compares 1.10.0 with 1.9.2 number by number. Anything that is not a plain version is never newer. */
        fun isNewer(candidate: String, installed: String): Boolean {
            val a = numbers(candidate) ?: return false
            val b = numbers(installed) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val d = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
                if (d != 0) return d > 0
            }
            return false
        }

        private fun numbers(version: String): List<Int>? =
            version.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
    }
}

@Serializable
data class Asset(
    val name: String, val size: Long = 0, @SerialName("browser_download_url") val url: String,
    /** "sha256:…", computed by GitHub when the file was uploaded. */
    val digest: String? = null,
)
