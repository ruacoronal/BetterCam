package com.bettercam.app.data

import android.content.Context
import androidx.core.content.edit
import com.bettercam.imaging.PhotoFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class CameraMode { TIMELAPSE, VIDEO, PHOTO, PORTRAIT, NIGHT, PRO;
    val isVideo get() = this == VIDEO || this == TIMELAPSE
}

/** [ratio] is long side over short side. */
enum class PhotoAspect(val ratio: Float, val label: String) {
    FOUR_THREE(4f / 3f, "4:3"), SIXTEEN_NINE(16f / 9f, "16:9"), SQUARE(1f, "1:1"), PANO(65f / 24f, "65:24")
}

enum class FlashSetting { AUTO, ON, OFF, TORCH }
enum class HdrSetting { AUTO, ON, OFF }
enum class GridStyle { OFF, THIRDS, GOLDEN, SQUARE, DIAGONAL }
enum class PhotoFormat { JPEG, ULTRA_HDR, RAW_JPEG }
enum class VideoSize { UHD, FHD, HD }
enum class VolumeKey { SHUTTER, ZOOM, SYSTEM }

/** NATURAL keeps the phone's sharpening and smoothing out of the picture; PHONE leaves everything to its maker. */
enum class Processing { NATURAL, PHONE }
enum class Metering { MATRIX, CENTRE, SPOT }
enum class AntiBanding { AUTO, HZ50, HZ60, OFF }
enum class PeakingColour(val rgb: Int) { RED(0xFF3B30), YELLOW(0xFFD60A), GREEN(0x32D74B), BLUE(0x409CFF), WHITE(0xFFFFFF) }
enum class VideoBitrate(val factor: Float) { STANDARD(1f), HIGH(1.8f), MAX(3f) }

@Serializable
data class AppSettings(
    val mode: CameraMode = CameraMode.PHOTO,
    val front: Boolean = false,
    val aspect: PhotoAspect = PhotoAspect.FOUR_THREE,
    val flash: FlashSetting = FlashSetting.AUTO,
    val hdr: HdrSetting = HdrSetting.AUTO,
    val timerSeconds: Int = 0,
    val grid: GridStyle = GridStyle.OFF,
    val level: Boolean = true,
    val lookId: String = "original",
    val lookIntensity: Float = 1f,
    /** The live "style" pad: lightness and warmth on top of any look, -1..1. */
    val tone: Float = 0f,
    val warmth: Float = 0f,
    val format: PhotoFormat = PhotoFormat.JPEG,
    val jpegQuality: Int = 96,
    val mirrorSelfies: Boolean = true,
    val scanCodes: Boolean = true,
    val shutterSound: Boolean = true,
    val haptics: Boolean = true,
    val volumeKey: VolumeKey = VolumeKey.SHUTTER,
    val keepMode: Boolean = true,
    val keepLook: Boolean = true,
    val histogram: Boolean = false,
    val zebra: Boolean = false,
    val peaking: Boolean = false,
    val falseColour: Boolean = false,
    val videoSize: VideoSize = VideoSize.FHD,
    val videoFps: Int = 30,
    val stabilize: Boolean = true,
    val microphone: Boolean = true,
    val timelapse: Int = 15,
    val aperture: Float = 2.8f,
    val processing: Processing = Processing.NATURAL,
    /** Develop the sensor data ourselves wherever the camera hands it out. */
    val fromRaw: Boolean = true,
    val sharpness: Float = 0f,
    val denoise: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val saveOriginal: Boolean = false,
    val metering: Metering = Metering.MATRIX,
    val antiBanding: AntiBanding = AntiBanding.AUTO,
    val opticalStabilizer: Boolean = true,
    /** Exposure steps between the three pictures of a bracket; 0 is off. */
    val bracket: Float = 0f,
    /** Seconds between pictures taken by themselves; 0 is off. */
    val interval: Int = 0,
    val peakingColour: PeakingColour = PeakingColour.RED,
    /** Brightness in percent from which the zebra shows. */
    val zebraLevel: Int = 97,
    val videoBitrate: VideoBitrate = VideoBitrate.STANDARD,
    val frame: PhotoFrame = PhotoFrame.NONE,
    val frameDate: Boolean = false,
    val autoUpdate: Boolean = true,
    val introSeen: Boolean = false,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<AppSettings> = state.asStateFlow()
    val value get() = state.value

    fun update(change: (AppSettings) -> AppSettings) {
        state.update(change)
        prefs.edit { putString(KEY, json.encodeToString(AppSettings.serializer(), state.value)) }
    }

    private fun load(): AppSettings {
        val saved = prefs.getString(KEY, null)?.let {
            runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull()
        } ?: return AppSettings()
        return saved.copy(
            mode = if (saved.keepMode) saved.mode else CameraMode.PHOTO,
            lookId = if (saved.keepLook) saved.lookId else "original",
            // A torch left on, or a forgotten timer, is never what you want on the next launch.
            flash = if (saved.flash == FlashSetting.TORCH) FlashSetting.AUTO else saved.flash,
            timerSeconds = 0,
        )
    }

    private companion object { const val KEY = "app" }
}

val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = false }
