package com.bettercam.app.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Range
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.DynamicRange
import androidx.camera.core.ImageCapture
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import com.bettercam.app.data.VideoSize
import com.bettercam.imaging.ColorMath

/** What the bound camera can really do. The UI only ever offers what is listed here. */
data class CameraCaps(
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    /** One-tap zoom steps: real lenses first, then useful crops. */
    val zoomStops: List<Float> = listOf(1f),
    val hasFlash: Boolean = false,
    val evRange: IntRange = 0..0,
    val evStep: Float = 1f / 3f,
    /** Null when the driver does not allow manual exposure. */
    val iso: Range<Int>? = null,
    val shutterNs: Range<Long>? = null,
    val maxFrameNs: Long = 0,
    /** In dioptres; 0 means fixed focus. */
    val nearestFocus: Float = 0f,
    val manualColour: Boolean = false,
    val awbModes: Set<Int> = emptySet(),
    /** White-balance gains (red, blue) this sensor needs at 5500 K. */
    val daylight: Pair<Float, Float> = 2.0f to 1.7f,
    val raw: Boolean = false,
    val ultraHdr: Boolean = false,
    val videoSizes: List<VideoSize> = listOf(VideoSize.HD),
    val videoFps: List<Int> = listOf(30),
    val stabilization: Boolean = false,
    val exposureLock: Boolean = false,
    val edgeModes: Set<Int> = emptySet(),
    val noiseModes: Set<Int> = emptySet(),
    val antiBanding: Set<Int> = emptySet(),
    val opticalStabilizer: Boolean = false,
    val meteringAreas: Boolean = false,
) {
    val manualExposure get() = iso != null && shutterNs != null
    /** Whether the maker's sharpening and smoothing can be turned off at all. */
    val plainPictures get() = CameraMetadata.EDGE_MODE_OFF in edgeModes || CameraMetadata.NOISE_REDUCTION_MODE_OFF in noiseModes || raw
    val manualFocus get() = nearestFocus > 0f
    val manualWhiteBalance get() = manualColour || awbModes.size > 2

    /** What a saved choice turns into on this camera. */
    fun videoSize(wanted: VideoSize) = videoSizes.firstOrNull { it >= wanted } ?: videoSizes.last()
    fun videoFps(wanted: Int) = if (wanted in videoFps) wanted else videoFps.first()

    companion object {
        fun of(info: CameraInfo): CameraCaps {
            val c = Camera2Interop.getCameraCharacteristics(info)
            val abilities = c[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]?.toSet().orEmpty()
            val manual = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in abilities
            val zoom = info.zoomState.value
            val low = zoom?.minZoomRatio ?: 1f
            val high = zoom?.maxZoomRatio ?: 1f
            val formats = runCatching { ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats }.getOrDefault(emptySet())
            val video = runCatching {
                Recorder.getVideoCapabilities(info).getSupportedQualities(DynamicRange.SDR)
            }.getOrDefault(emptyList())
            val sizes = VideoSize.entries.filter { it.quality in video }.ifEmpty { listOf(VideoSize.HD) }
            val fps = info.supportedFrameRateRanges
            return CameraCaps(
                minZoom = low, maxZoom = high, zoomStops = zoomStops(c, low, high),
                hasFlash = info.hasFlashUnit(),
                evRange = info.exposureState.exposureCompensationRange.let { it.lower..it.upper },
                evStep = info.exposureState.exposureCompensationStep.toFloat().takeIf { it > 0f } ?: (1f / 3f),
                iso = if (manual) c[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE] else null,
                shutterNs = if (manual) c[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE] else null,
                maxFrameNs = c[CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION] ?: 0,
                nearestFocus = if (manual && CameraMetadata.CONTROL_AF_MODE_OFF in c[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]!!.toSet())
                    c[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f else 0f,
                manualColour = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in abilities,
                awbModes = c[CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES]?.toSet().orEmpty(),
                daylight = daylightGains(c) ?: (2.0f to 1.7f),
                raw = ImageCapture.OUTPUT_FORMAT_RAW_JPEG in formats,
                ultraHdr = Build.VERSION.SDK_INT >= 34 && ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR in formats,
                videoSizes = sizes,
                videoFps = listOf(24, 30, 60).filter { want -> fps.any { it.upper == want } }.ifEmpty { listOf(30) },
                stabilization = Recorder.getVideoCapabilities(info).isStabilizationSupported,
                exposureLock = c[CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE] == true,
                edgeModes = c[CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES]?.toSet().orEmpty(),
                noiseModes = c[CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES]?.toSet().orEmpty(),
                antiBanding = c[CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES]?.toSet().orEmpty(),
                opticalStabilizer = c[CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION]?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
                meteringAreas = (c[CameraCharacteristics.CONTROL_MAX_REGIONS_AE] ?: 0) > 0,
            )
        }

        private fun zoomStops(c: CameraCharacteristics, low: Float, high: Float): List<Float> {
            val stops = sortedSetOf<Float>()
            if (low < 0.95f) stops += low
            stops += 1f
            // Focal lengths of the physical lenses behind a logical camera are not comparable without
            // their sensor sizes, and vendors often hide them, so the usual steps are offered instead.
            for (step in listOf(2f, 5f, 10f)) if (high >= step * 1.02f) stops += step
            return stops.take(5)
        }

        /** Derived from the sensor's own calibration, so "5500 K" means the same on every phone. */
        private fun daylightGains(c: CameraCharacteristics): Pair<Float, Float>? {
            val m = c[CameraCharacteristics.SENSOR_COLOR_TRANSFORM2] ?: c[CameraCharacteristics.SENSOR_COLOR_TRANSFORM1] ?: return null
            val rgb = ColorMath.kelvinToRgb(5500f)
            val x = 0.4124f * rgb[0] + 0.3576f * rgb[1] + 0.1805f * rgb[2]
            val y = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2]
            val z = 0.0193f * rgb[0] + 0.1192f * rgb[1] + 0.9505f * rgb[2]
            fun row(r: Int) = m.getElement(0, r).toFloat() * x + m.getElement(1, r).toFloat() * y + m.getElement(2, r).toFloat() * z
            val red = row(0)
            val green = row(1)
            val blue = row(2)
            if (red <= 0.05f || green <= 0.05f || blue <= 0.05f) return null
            return (green / red to green / blue).takeIf { it.first in 0.8f..4f && it.second in 0.8f..4f }
        }
    }
}

val VideoSize.quality: Quality
    get() = when (this) {
        VideoSize.UHD -> Quality.UHD
        VideoSize.FHD -> Quality.FHD
        VideoSize.HD -> Quality.HD
    }

/** What phones usually spend at 30 frames per second. */
val VideoSize.bitrate: Int
    get() = when (this) {
        VideoSize.UHD -> 48_000_000
        VideoSize.FHD -> 17_000_000
        VideoSize.HD -> 10_000_000
    }
