package com.bettercam.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.CameraControlCamera2Interop
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPoint
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCase
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.bettercam.app.data.AntiBanding
import com.bettercam.app.data.Metering
import com.bettercam.app.data.PhotoFormat
import com.bettercam.app.data.VideoSize
import com.bettercam.app.gl.LiveEffect
import com.bettercam.app.gl.LiveProcessor
import com.bettercam.imaging.ColorMath
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Changing any of these rebuilds the camera session; everything else is adjusted on the fly. */
data class SessionSpec(
    val front: Boolean,
    val video: Boolean,
    val wide: Boolean,
    val format: PhotoFormat = PhotoFormat.JPEG,
    val jpegQuality: Int = 96,
    val videoSize: VideoSize = VideoSize.FHD,
    val fps: Int = 30,
    val stabilize: Boolean = true,
    val mirror: Boolean = true,
    val bitrate: Float = 1f,
)

/** How much of the maker's own processing is allowed, and how the meter works. */
data class Tuning(
    val natural: Boolean = true,
    val metering: Metering = Metering.MATRIX,
    val antiBanding: AntiBanding = AntiBanding.AUTO,
    val opticalStabilizer: Boolean = true,
)

/** Null means automatic. */
data class ManualControls(
    val iso: Int? = null,
    val shutterNs: Long? = null,
    /** 0 = infinity, 1 = as close as the lens goes. */
    val focus: Float? = null,
    val kelvin: Int? = null,
    val tint: Float = 0f,
) {
    val exposure get() = iso != null || shutterNs != null
    val isAuto get() = !exposure && focus == null && kelvin == null
}

/** Values the camera reports for the current frame. */
data class Readout(
    val iso: Int = 0,
    val shutterNs: Long = 0,
    val focusDioptres: Float = 0f,
    val aeConverged: Boolean = true,
)

data class RecordingState(val paused: Boolean = false, val durationNs: Long = 0, val level: Float = 0f)

/** One JPEG on disk, [rotation] degrees clockwise away from upright. */
class ShotFile(val file: File, val rotation: Int, val raw: File? = null, val zoom: Float = 1f)

/** Owns CameraX. All public functions must be called on the main thread. */
class CameraEngine(private val context: Context, val processor: LiveProcessor) : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private val main = ContextCompat.getMainExecutor(context)
    private val io = Executors.newSingleThreadExecutor()
    private val binding = Mutex()
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var photo: ImageCapture? = null
    private var video: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null
    private var manual = ManualControls()
    private var tuning = Tuning()
    private var solved: Pair<Int, Long>? = null
    private var autoTransform: ColorSpaceTransform? = null
    private var lastReadout = 0L
    private var rotation = Surface.ROTATION_0

    private val _caps = MutableStateFlow(CameraCaps())
    val caps: StateFlow<CameraCaps> = _caps.asStateFlow()
    private val _readout = MutableStateFlow(Readout())
    val readout: StateFlow<Readout> = _readout.asStateFlow()
    private val _zoom = MutableStateFlow(1f)
    val zoom: StateFlow<Float> = _zoom.asStateFlow()
    private val _recording = MutableStateFlow<RecordingState?>(null)
    val recordingState: StateFlow<RecordingState?> = _recording.asStateFlow()
    private val _error = MutableStateFlow<CameraProblem?>(null)
    val error: StateFlow<CameraProblem?> = _error.asStateFlow()

    /** False on the rare device without a working GL pipeline; looks are then applied to photos only. */
    var liveEffects = true
        private set

    init {
        registry.currentState = Lifecycle.State.CREATED
    }

    /** Opens or closes the camera without losing its configuration. */
    fun setActive(active: Boolean) {
        registry.currentState = if (active) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
    }

    fun attach(provider: Preview.SurfaceProvider?) {
        surfaceProvider = provider
        preview?.surfaceProvider = provider
    }

    /** When the screen turns, the new viewfinder arrives before the old one leaves, so the old one may only take itself away. */
    fun detach(provider: Preview.SurfaceProvider): Boolean {
        if (surfaceProvider !== provider) return false
        attach(null)
        return true
    }

    suspend fun hasCamera(front: Boolean): Boolean =
        runCatching { ProcessCameraProvider.awaitInstance(context).hasCamera(selector(front)) }.getOrDefault(false)

    private fun selector(front: Boolean) =
        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    suspend fun bind(spec: SessionSpec) = binding.withLock {
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val wanted = selector(spec.front)
            val selector = when {
                provider.hasCamera(wanted) -> wanted
                provider.hasCamera(selector(!spec.front)) -> selector(!spec.front)
                provider.availableCameraInfos.isNotEmpty() -> provider.availableCameraInfos.first().cameraSelector
                else -> {
                    _error.value = CameraProblem.NONE_FOUND
                    return@withLock
                }
            }
            val caps = CameraCaps.of(provider.getCameraInfo(selector))
            // From the ideal session down to the plainest one every camera must support.
            val attempts = listOf(
                spec to true,
                spec.copy(format = PhotoFormat.JPEG, fps = 30, stabilize = false, videoSize = minOf(spec.videoSize, VideoSize.HD)) to true,
                spec.copy(format = PhotoFormat.JPEG, fps = 30, stabilize = false, videoSize = VideoSize.HD) to false,
            )
            var failure: Exception? = null
            for ((candidate, effects) in attempts) {
                try {
                    bindOnce(provider, selector, candidate, caps, effects)
                    liveEffects = effects
                    failure = null
                    break
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Session not supported: $candidate effects=$effects", e)
                    failure = e
                }
            }
            if (failure != null) throw failure
            _error.value = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Cannot open the camera", e)
            _error.value = CameraProblem.FAILED
        }
    }

    private fun bindOnce(provider: ProcessCameraProvider, selector: CameraSelector, spec: SessionSpec, caps: CameraCaps, effects: Boolean) {
        provider.unbindAll()
        val ratio = if (spec.wide || spec.video) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val previewSize = if (spec.wide || spec.video) Size(1920, 1080) else Size(1440, 1080)
        val newPreview = Preview.Builder().setResolutionSelector(
            ResolutionSelector.Builder().setAspectRatioStrategy(ratio)
                .setResolutionStrategy(ResolutionStrategy(previewSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build(),
        ).build()
        val output: UseCase
        var newPhoto: ImageCapture? = null
        var newVideo: VideoCapture<Recorder>? = null
        if (spec.video) {
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(spec.videoSize.quality, FallbackStrategy.lowerQualityOrHigherThan(spec.videoSize.quality)))
                .setAspectRatio(AspectRatio.RATIO_16_9)
                .apply { if (spec.bitrate > 1f) setTargetVideoEncodingBitRate((spec.videoSize.bitrate * spec.bitrate * (if (spec.fps > 30) 1.5f else 1f)).toInt()) }
                .build()
            newVideo = VideoCapture.Builder(recorder).apply {
                if (spec.fps in caps.videoFps) setTargetFrameRate(Range(spec.fps, spec.fps))
                if (spec.stabilize && caps.stabilization) setVideoStabilizationEnabled(true)
                setMirrorMode(if (spec.mirror) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF)
                setTargetRotation(rotation)
            }.build()
            output = newVideo
        } else {
            val format = when {
                spec.format == PhotoFormat.RAW_JPEG && caps.raw -> ImageCapture.OUTPUT_FORMAT_RAW_JPEG
                spec.format == PhotoFormat.ULTRA_HDR && caps.ultraHdr -> ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
                else -> ImageCapture.OUTPUT_FORMAT_JPEG
            }
            newPhoto = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(
                    ResolutionSelector.Builder().setAspectRatioStrategy(ratio)
                        .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build(),
                )
                .setJpegQuality(spec.jpegQuality.coerceIn(80, 100))
                .setOutputFormat(format)
                .setTargetRotation(rotation)
                .build()
            output = newPhoto
        }
        val group = UseCaseGroup.Builder().addUseCase(newPreview).addUseCase(output)
        if (effects) group.addEffect(LiveEffect(processor))
        newPreview.surfaceProvider = surfaceProvider
        val bound = provider.bindToLifecycle(this, selector, group.build())
        camera = bound
        preview = newPreview
        photo = newPhoto
        video = newVideo
        _caps.value = caps
        solved = null
        autoTransform = null
        _zoom.value = 1f
        bound.cameraInfo.cameraState.removeObservers(this)
        bound.cameraInfo.cameraState.observe(this) { state ->
            _error.value = when (state.error?.code) {
                null -> null
                CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> CameraProblem.IN_USE
                CameraState.ERROR_CAMERA_DISABLED -> CameraProblem.DISABLED
                CameraState.ERROR_CAMERA_FATAL_ERROR -> CameraProblem.FAILED
                else -> _error.value
            }
        }
        applyManual(manual, solved)
        applyTuning(tuning)
    }

    fun applyTuning(value: Tuning) {
        tuning = value
        options { writeTuning() }
        meter()
    }

    /** These stay in force for the live view, single pictures and bursts alike. */
    private fun CameraControlCamera2Interop.writeTuning() {
        val c = _caps.value
        val t = tuning
        fun choose(key: CaptureRequest.Key<Int>, offered: Set<Int>, vararg wanted: Int) {
            val mode = wanted.firstOrNull { it in offered }
            if (t.natural && mode != null) setCaptureRequestOption(key, mode) else clearCaptureRequestOption(key)
        }
        choose(CaptureRequest.EDGE_MODE, c.edgeModes, CameraMetadata.EDGE_MODE_OFF)
        choose(CaptureRequest.NOISE_REDUCTION_MODE, c.noiseModes, CameraMetadata.NOISE_REDUCTION_MODE_OFF, CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL)
        val banding = when (t.antiBanding) {
            AntiBanding.AUTO -> null
            AntiBanding.HZ50 -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ
            AntiBanding.HZ60 -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ
            AntiBanding.OFF -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_OFF
        }
        if (banding != null && banding in c.antiBanding) setCaptureRequestOption(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, banding)
        else clearCaptureRequestOption(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE)
        if (c.opticalStabilizer && !t.opticalStabilizer) setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        else clearCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE)
    }

    /** Points the light meter at the middle, or hands it back the whole picture. */
    private fun meter() {
        val control = camera?.cameraControl ?: return
        if (tuning.metering == Metering.MATRIX || !_caps.value.meteringAreas) { control.cancelFocusAndMetering(); return }
        val size = if (tuning.metering == Metering.SPOT) 0.05f else 0.35f
        val middle = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f, size)
        control.startFocusAndMetering(FocusMeteringAction.Builder(middle, FocusMeteringAction.FLAG_AE).disableAutoCancel().build())
    }

    // ---- live controls ----

    fun setZoom(ratio: Float) {
        val c = _caps.value
        val z = ratio.coerceIn(c.minZoom, c.maxZoom)
        _zoom.value = z
        camera?.cameraControl?.setZoomRatio(z)
    }

    fun setTorch(on: Boolean) {
        if (_caps.value.hasFlash) camera?.cameraControl?.enableTorch(on)
    }

    fun setFlash(mode: Int) {
        photo?.flashMode = mode
    }

    fun setScreenFlash(flash: ImageCapture.ScreenFlash?) {
        photo?.screenFlash = flash
    }

    fun setExposureCompensation(ev: Float) {
        val c = _caps.value
        if (c.evRange.isEmpty() || c.evRange.first == c.evRange.last) return
        camera?.cameraControl?.setExposureCompensationIndex(Math.round(ev / c.evStep).coerceIn(c.evRange.first, c.evRange.last))
    }

    /** Resolves once focus settles. [hold] keeps focus and exposure until [releaseFocus]. */
    suspend fun focus(point: MeteringPoint, hold: Boolean): Boolean {
        val control = camera?.cameraControl ?: return false
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE).apply {
            if (hold) disableAutoCancel() else setAutoCancelDuration(5, java.util.concurrent.TimeUnit.SECONDS)
        }.build()
        val ok = runCatching { control.startFocusAndMetering(action).await().isFocusSuccessful }.getOrDefault(false)
        if (hold && _caps.value.exposureLock) options { setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true) }
        return ok
    }

    fun releaseFocus() {
        meter()
        options { clearCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK) }
    }

    /**
     * [auto] supplies ISO and shutter for whichever of the two the user left on automatic.
     */
    fun applyManual(controls: ManualControls, auto: Pair<Int, Long>?) {
        manual = controls
        solved = auto
        options { writeManual(PREVIEW_MAX_EXPOSURE_NS) }
    }

    private fun CameraControlCamera2Interop.writeManual(longestNs: Long) {
        val c = _caps.value
        val m = manual
        if (m.exposure && c.iso != null && c.shutterNs != null) {
            val iso = c.iso.clamp(m.iso ?: solved?.first ?: _readout.value.iso)
            val time = c.shutterNs.clamp(m.shutterNs ?: solved?.second ?: _readout.value.shutterNs)
            // The viewfinder must stay fluid: past the limit it shows the same brightness through ISO instead.
            val shown = minOf(time, longestNs)
            val shownIso = c.iso.clamp((iso.toDouble() * time / shown).toLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, if (shown < time) shownIso else iso)
            setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shown)
            setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(shown, 33_333_333L))
        } else {
            clearCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE)
            clearCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY)
            clearCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME)
            clearCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION)
        }
        if (m.focus != null && c.manualFocus) {
            setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            // Squared, because the useful range is crowded near infinity.
            setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, m.focus * m.focus * c.nearestFocus)
        } else {
            clearCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE)
            clearCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE)
        }
        writeWhiteBalance(c, m)
    }

    private fun CameraControlCamera2Interop.writeWhiteBalance(c: CameraCaps, m: ManualControls) {
        val transform = autoTransform
        clearCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE)
        clearCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS)
        clearCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM)
        clearCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE)
        if (m.kelvin == null) return
        if (c.manualColour && transform != null) {
            val g = ColorMath.whiteBalanceGains(m.kelvin.toFloat(), m.tint, c.daylight.first, c.daylight.second)
            setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, RggbChannelVector(g[0], g[1], g[1], g[2]))
            setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
        } else {
            // Basic cameras only know presets: take the closest one.
            val mode = PRESETS.filter { it.second in c.awbModes }.minByOrNull { abs(it.first - m.kelvin) }?.second ?: return
            setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, mode)
        }
    }

    private fun options(block: CameraControlCamera2Interop.() -> Unit) = camera?.cameraControl?.applyCamera2InteropAsync {
        setRepeatingCaptureCallback(io, monitor)
        block()
    }

    private suspend fun optionsApplied(block: CameraControlCamera2Interop.() -> Unit) {
        val future = options(block) ?: return
        withTimeoutOrNull(1500) { runCatching { future.await() } }
    }

    private val monitor = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (result[CaptureResult.CONTROL_AWB_MODE] == CameraMetadata.CONTROL_AWB_MODE_AUTO) {
                result[CaptureResult.COLOR_CORRECTION_TRANSFORM]?.let { autoTransform = it }
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastReadout < 120) return
            lastReadout = now
            val ae = result[CaptureResult.CONTROL_AE_STATE]
            _readout.value = Readout(
                iso = result[CaptureResult.SENSOR_SENSITIVITY] ?: 0,
                shutterNs = result[CaptureResult.SENSOR_EXPOSURE_TIME] ?: 0,
                focusDioptres = result[CaptureResult.LENS_FOCUS_DISTANCE] ?: 0f,
                aeConverged = ae == null || ae != CameraMetadata.CONTROL_AE_STATE_SEARCHING,
            )
        }
    }

    fun setRotation(value: Int) {
        rotation = value
        photo?.targetRotation = value
        if (recording == null) video?.targetRotation = value
    }

    // ---- photos ----

    /** Takes one picture and writes it to [folder]. */
    suspend fun shoot(folder: File): ShotFile {
        val capture = photo ?: throw IllegalStateException("Camera is not ready")
        val long = manual.exposure && (manual.shutterNs ?: 0) > PREVIEW_MAX_EXPOSURE_NS
        if (long) optionsApplied { writeManual(Long.MAX_VALUE) }
        try {
            return if (capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) shootRaw(capture, folder) else shootJpeg(capture, folder)
        } finally {
            if (long) options { writeManual(PREVIEW_MAX_EXPOSURE_NS) }
        }
    }

    private suspend fun shootJpeg(capture: ImageCapture, folder: File): ShotFile = suspendCancellableCoroutine { next ->
        capture.takePicture(io, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val result = runCatching {
                    image.use {
                        check(it.format == ImageFormat.JPEG || it.format == JPEG_R) { "Unexpected format ${it.format}" }
                        val file = File.createTempFile("shot", ".jpg", folder)
                        file.outputStream().channel.use { out ->
                            val buffer = it.planes[0].buffer
                            buffer.rewind()
                            while (buffer.hasRemaining()) out.write(buffer)
                        }
                        ShotFile(file, it.imageInfo.rotationDegrees, zoom = _zoom.value)
                    }
                }
                if (next.isActive) next.resumeWith(result) else result.getOrNull()?.file?.delete()
            }

            override fun onError(e: ImageCaptureException) {
                if (next.isActive) next.resumeWithException(e)
            }
        })
    }

    private suspend fun shootRaw(capture: ImageCapture, folder: File): ShotFile = suspendCancellableCoroutine { next ->
        val dng = File.createTempFile("shot", ".dng", folder)
        val jpeg = File.createTempFile("shot", ".jpg", folder)
        var saved = 0
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(dng).build(), ImageCapture.OutputFileOptions.Builder(jpeg).build(), io,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                    // Called once per file; the shot is complete when both are there.
                    if (++saved < 2) return
                    val degrees = androidx.exifinterface.media.ExifInterface(jpeg).rotationDegrees
                    if (next.isActive) next.resume(ShotFile(jpeg, degrees, dng, _zoom.value))
                }

                override fun onError(e: ImageCaptureException) {
                    dng.delete()
                    jpeg.delete()
                    if (next.isActive) next.resumeWithException(e)
                }
            },
        )
    }

    /**
     * Shoots [count] equally exposed frames, each [stops] darker than the meter suggests.
     * With manual sensor access, exposure times are capped at [longestNs] so that hands can hold them.
     */
    suspend fun shootBurst(folder: File, count: Int, stops: Float, longestNs: Long, onFrame: (Int) -> Unit): List<ShotFile> {
        val c = _caps.value
        val metered = _readout.value
        val shots = ArrayList<ShotFile>()
        val direct = c.iso != null && c.shutterNs != null && metered.iso > 0 && metered.shutterNs > 0 && !manual.exposure
        val index = Math.round(-stops / c.evStep).coerceIn(c.evRange.first, c.evRange.last)
        try {
            if (direct) {
                val total = metered.iso.toDouble() * metered.shutterNs / Math.pow(2.0, stops.toDouble())
                val time = c.shutterNs!!.clamp((total / c.iso!!.lower).toLong().coerceAtMost(longestNs))
                val iso = c.iso.clamp((total / time).toInt())
                optionsApplied {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                    setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                    setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
                    setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(time, 33_333_333L))
                }
            } else if (index != 0 && !manual.exposure) {
                withTimeoutOrNull(1500) { runCatching { camera?.cameraControl?.setExposureCompensationIndex(index)?.await() } }
            }
            repeat(count) {
                shots += shoot(folder)
                onFrame(it + 1)
            }
        } catch (e: Exception) {
            // A partial burst is still a picture.
            if (shots.isEmpty() || e is kotlinx.coroutines.CancellationException) {
                shots.forEach { it.file.delete() }
                throw e
            }
        } finally {
            options { writeManual(PREVIEW_MAX_EXPOSURE_NS) }
            if (!direct && index != 0) camera?.cameraControl?.setExposureCompensationIndex(0)
        }
        return shots
    }

    // ---- video ----

    @SuppressLint("MissingPermission")
    fun startRecording(options: MediaStoreOutputOptions, audio: Boolean, speed: Int, onDone: (android.net.Uri?) -> Unit) {
        val target = video ?: return
        if (recording != null) return
        lapseDone = 0
        val pending = target.output.prepareRecording(context, options)
        if (audio) pending.withAudioEnabled()
        _recording.value = RecordingState()
        recording = pending.start(main) { event ->
            when (event) {
                // The encoder drops frames stamped before its own start, so the time-lapse clock starts after it.
                is VideoRecordEvent.Start -> if (speed > 1) { processor.startLapse(speed); lapseSince = SystemClock.elapsedRealtime(); lapseTick.run() }
                is VideoRecordEvent.Status -> if (speed <= 1) _recording.value = _recording.value?.copy(
                    durationNs = event.recordingStats.recordedDurationNanos,
                    level = event.recordingStats.audioStats.audioAmplitude.toFloat().coerceIn(0f, 1f),
                )
                is VideoRecordEvent.Pause -> _recording.value = _recording.value?.copy(paused = true, level = 0f)
                is VideoRecordEvent.Resume -> _recording.value = _recording.value?.copy(paused = false)
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    lapseSince = 0
                    processor.startLapse(1)
                    _recording.value = null
                    video?.targetRotation = rotation
                    // "Source inactive" still leaves a playable file, for instance after a phone call.
                    val usable = !event.hasError() || event.error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE ||
                        event.error == VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE ||
                        event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                    if (event.hasError()) Log.w(TAG, "Recording ended with error ${event.error}", event.cause)
                    onDone(if (usable) event.outputResults.outputUri else null)
                }
            }
        }
    }

    /** Real time of the running time-lapse, up to its last pause; the recorder only knows the length of the clip. */
    private var lapseDone = 0L
    private var lapseSince = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val lapseTick = object : Runnable {
        override fun run() {
            if (lapseSince == 0L) return
            _recording.value = _recording.value?.copy(durationNs = (lapseDone + SystemClock.elapsedRealtime() - lapseSince) * 1_000_000)
            handler.postDelayed(this, 250)
        }
    }

    /** CameraX pauses by wall clock, which a time-lapse does not follow, so that one pauses in the processor. */
    fun pauseRecording() {
        if (lapseSince == 0L) { recording?.pause(); return }
        processor.pauseLapse(true)
        lapseDone += (SystemClock.elapsedRealtime() - lapseSince).coerceAtLeast(1)
        lapseSince = 0
        _recording.value = _recording.value?.copy(paused = true)
    }

    fun resumeRecording() {
        if (lapseDone == 0L) { recording?.resume(); return }
        processor.pauseLapse(false)
        lapseSince = SystemClock.elapsedRealtime()
        _recording.value = _recording.value?.copy(paused = false)
        lapseTick.run()
    }

    fun stopRecording() { recording?.stop() }

    fun release() {
        recording?.stop()
        registry.currentState = Lifecycle.State.DESTROYED
        io.shutdown()
    }

    companion object {
        private const val TAG = "CameraEngine"
        private const val JPEG_R = 0x1005

        /** Longest exposure the live view uses; longer ones apply to the photo only. */
        const val PREVIEW_MAX_EXPOSURE_NS = 125_000_000L

        private val PRESETS = listOf(
            2800 to CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
            3500 to CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT,
            4200 to CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
            5500 to CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
            6500 to CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            7500 to CameraMetadata.CONTROL_AWB_MODE_SHADE,
        )
    }
}

enum class CameraProblem { NONE_FOUND, IN_USE, DISABLED, FAILED }
