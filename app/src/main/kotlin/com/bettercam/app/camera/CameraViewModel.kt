package com.bettercam.app.camera

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.media.MediaActionSound
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageCapture
import androidx.camera.core.MeteringPoint
import androidx.camera.video.MediaStoreOutputOptions
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bettercam.app.app
import com.bettercam.app.data.AppSettings
import com.bettercam.app.data.CameraMode
import com.bettercam.app.data.FlashSetting
import com.bettercam.app.data.HdrSetting
import com.bettercam.app.data.PhotoAspect
import com.bettercam.app.data.PhotoFormat
import com.bettercam.app.data.Processing
import com.bettercam.app.gl.LiveLook
import com.bettercam.app.gl.LiveProcessor
import com.bettercam.app.gl.Sampling
import com.bettercam.app.photo.FinishChoice
import com.bettercam.app.photo.ShotJob
import com.bettercam.app.photo.ShotKind
import com.bettercam.app.photo.SubjectMask
import com.bettercam.app.photo.styleRecipe
import com.bettercam.app.photo.toBitmap
import com.bettercam.imaging.AutoExposureLoop
import com.bettercam.imaging.DetailRecipe
import com.bettercam.imaging.GeometryOps
import com.bettercam.imaging.Histogram
import com.bettercam.imaging.Look
import com.bettercam.imaging.Looks
import com.bettercam.imaging.Matting
import com.bettercam.imaging.Raster
import com.bettercam.imaging.bakeColor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Progress of a multi-frame shot, 0..1. */
data class MergeProgress(val kind: ShotKind, val share: Float)

enum class CameraMessage { CAPTURE_FAILED, SAVE_FAILED, NO_PERSON, RECORDING_FAILED }

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app
    val settings: StateFlow<AppSettings> = app.settings.flow
    val processor = LiveProcessor()
    val engine = CameraEngine(application, processor)
    val motion = MotionSensor(application)

    private val _manual = MutableStateFlow(ManualControls())
    val manual: StateFlow<ManualControls> = _manual.asStateFlow()
    private val _ev = MutableStateFlow(0f)
    val ev: StateFlow<Float> = _ev.asStateFlow()
    private val _countdown = MutableStateFlow<Int?>(null)
    val countdown: StateFlow<Int?> = _countdown.asStateFlow()
    private val _merge = MutableStateFlow<MergeProgress?>(null)
    val merge: StateFlow<MergeProgress?> = _merge.asStateFlow()
    private val _burst = MutableStateFlow(0)
    val burst: StateFlow<Int> = _burst.asStateFlow()
    private val _histogram = MutableStateFlow<Histogram?>(null)
    val histogram: StateFlow<Histogram?> = _histogram.asStateFlow()
    private val _lookThumbs = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val lookThumbs: StateFlow<Map<String, ImageBitmap>> = _lookThumbs.asStateFlow()
    private val _code = MutableStateFlow<ScannedCode?>(null)
    val code: StateFlow<ScannedCode?> = _code.asStateFlow()
    private val _dark = MutableStateFlow(false)
    val dark: StateFlow<Boolean> = _dark.asStateFlow()
    private val _curtain = MutableStateFlow<ImageBitmap?>(null)

    /** The last frame, shown blurred while the camera restarts. */
    val curtain: StateFlow<ImageBitmap?> = _curtain.asStateFlow()
    private val _starting = MutableStateFlow(true)
    val starting: StateFlow<Boolean> = _starting.asStateFlow()
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private val _personFound = MutableStateFlow(false)
    val personFound: StateFlow<Boolean> = _personFound.asStateFlow()

    /** Fires when the shutter opens, for the blink. */
    private val _blink = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val blink: SharedFlow<Unit> = _blink.asSharedFlow()
    private val _messages = MutableSharedFlow<CameraMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<CameraMessage> = _messages.asSharedFlow()

    private val sounds = MediaActionSound()
    private val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scanner = CodeScanner()
    private val scanning = AtomicBoolean()
    private val segmenting = AtomicBoolean()
    private val previewing = AtomicBoolean()
    private var segmenter: SubjectMask? = null
    private val loop = AutoExposureLoop()
    private var solved: Pair<Int, Long>? = null
    private var lastSeen: Raster? = null
    private var shutterJob: Job? = null
    private var burstJob: Job? = null
    private var burstHeld = false
    private var zoomJob: Job? = null
    private var looksOpen = false
    private var shown = false
    /** Set when a camera promises RAW but fails to deliver it. */
    private val rawBroken = MutableStateFlow(false)
    private val _series = MutableStateFlow(false)

    /** Whether pictures are being taken at intervals. */
    val series: StateFlow<Boolean> = _series.asStateFlow()
    private var smoothMask: com.bettercam.imaging.Plane? = null
    private val permitted = MutableStateFlow(false)
    private var screenFlash: ImageCapture.ScreenFlash? = null
    @Volatile private var lastCodeAt = 0L

    init {
        sounds.load(MediaActionSound.SHUTTER_CLICK)
        sounds.load(MediaActionSound.START_VIDEO_RECORDING)
        sounds.load(MediaActionSound.STOP_VIDEO_RECORDING)
        processor.onFirstFrame = {
            _starting.value = false
        }
        viewModelScope.launch {
            combine(permitted, settings, rawBroken) { ok, s, broken -> if (ok) s.sessionSpec(broken) else null }
                .distinctUntilChanged().filterNotNull().collectLatest { spec ->
                    showCurtain()
                    resetControls()
                    engine.bind(spec)
                    applyFlash()
                    if (!engine.liveEffects) _starting.value = false
                    // Never leave the curtain down if a driver swallows the first frame.
                    delay(2500)
                    _starting.value = false
                    if (engine.liveEffects) keepAlive(spec)
                }
        }
        viewModelScope.launch {
            combine(settings, app.looks.customLooks) { s, _ -> s }.map { s ->
                LookKey(s.lookId, s.lookIntensity, s.tone, s.warmth, s.contrast, s.saturation, s.aspect, s.zebra, s.peaking, s.falseColour, s.mode, s.aperture, s.peakingColour.rgb, s.zebraLevel)
            }.distinctUntilChanged().conflate().collect { processor.look = withContext(Dispatchers.Default) { it.bake() } }
        }
        viewModelScope.launch {
            settings.map { Triple(it.mode, it.scanCodes, it.flash) }.distinctUntilChanged().collect { updateSamplers(); applyFlash() }
        }
        viewModelScope.launch {
            settings.map { Tuning(it.processing == Processing.NATURAL, it.metering, it.antiBanding, it.opticalStabilizer) }.distinctUntilChanged().collect(engine::applyTuning)
        }
        viewModelScope.launch { motion.attitude.map { it.surfaceRotation }.distinctUntilChanged().collect(engine::setRotation) }
        viewModelScope.launch { app.pipeline.failures.collect { _messages.tryEmit(CameraMessage.SAVE_FAILED) } }
        viewModelScope.launch {
            engine.readout.collect { r ->
                // ISO times seconds: roughly "a dim living room" and darker.
                val need = r.iso * (r.shutterNs / 1e9f)
                if (r.iso > 0 && _manual.value.isAuto) _dark.value = if (_dark.value) need > 32f else need > 48f
            }
        }
    }

    /** Runs as long as this session does and opens it again should its frames stop coming. */
    private suspend fun keepAlive(spec: SessionSpec) {
        val watch = FrameWatch().apply { rest(SystemClock.elapsedRealtime()) }
        while (true) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val busy = engine.recordingState.value != null || _merge.value != null || shutterJob?.isActive == true || burstJob?.isActive == true
            // Another app may hold the camera; CameraX takes it back by itself.
            val taken = engine.error.value == CameraProblem.IN_USE || engine.error.value == CameraProblem.DISABLED
            if (!shown || busy || taken) watch.rest(now)
            else if (watch.stalled(now, processor.lastFrameAt)) {
                Log.w(TAG, "No frames, opening the camera again")
                showCurtain()
                engine.bind(spec)
                applyFlash()
                delay(2500)
                _starting.value = false
                watch.rest(SystemClock.elapsedRealtime())
            }
        }
    }

    private data class LookKey(
        val id: String, val intensity: Float, val tone: Float, val warmth: Float, val contrast: Float, val saturation: Float, val aspect: PhotoAspect, val zebra: Boolean,
        val peaking: Boolean, val falseColour: Boolean, val mode: CameraMode, val aperture: Float,
        val peak: Int, val zebraLevel: Int,
    )

    private fun LookKey.bake(): LiveLook {
        val look = app.looks.byId(id)
        val pro = mode == CameraMode.PRO || mode.isVideo
        return LiveLook(
            lut = bakeColor(styleRecipe(tone, warmth, contrast, saturation), look, intensity, app.looks.cube(look)),
            detail = (look?.detail ?: DetailRecipe()).scaled(intensity),
            aspect = if (mode.isVideo) 16f / 9f else aspect.ratio,
            zebra = zebra && pro, peaking = peaking && pro, falseColour = falseColour && pro,
            blur = if (mode == CameraMode.PORTRAIT) 0.022f * (1.8f / aperture) else 0f,
            peakingColour = peak, zebraFrom = zebraLevel / 100f,
        )
    }

    /** RAW and Ultra HDR frames cannot be merged, so only the modes that keep single pictures ask for them. */
    private fun AppSettings.photoFormat(rawBroken: Boolean) = when {
        mode == CameraMode.PRO && format != PhotoFormat.JPEG -> format
        mode == CameraMode.PHOTO && format == PhotoFormat.ULTRA_HDR -> format
        processing == Processing.NATURAL && fromRaw && !rawBroken && (mode == CameraMode.PRO || mode == CameraMode.PORTRAIT || mode == CameraMode.PHOTO && hdr != HdrSetting.ON) -> PhotoFormat.RAW_JPEG
        else -> PhotoFormat.JPEG
    }

    private fun AppSettings.sessionSpec(rawBroken: Boolean) = SessionSpec(
        front = front, video = mode.isVideo,
        wide = !mode.isVideo && aspect == PhotoAspect.SIXTEEN_NINE,
        format = photoFormat(rawBroken),
        jpegQuality = jpegQuality, videoSize = videoSize,
        fps = if (mode == CameraMode.TIMELAPSE) 30 else videoFps, stabilize = stabilize, mirror = mirrorSelfies, bitrate = videoBitrate.factor,
    )

    fun onPermission(granted: Boolean) { permitted.value = granted }

    fun onVisible(visible: Boolean) {
        shown = visible
        if (visible) processor.expectFrame()
        engine.setActive(visible)
        if (visible) {
            motion.start()
        } else {
            showCurtain()
            motion.stop()
            shutterJob?.cancel()
            _countdown.value = null
            endBurst()
            engine.stopRecording()
        }
    }

    private fun showCurtain() {
        _curtain.value = lastSeen?.toBitmap()?.asImageBitmap()
        _starting.value = true
        _code.value = null
    }

    private fun resetControls() {
        _ev.value = 0f
        _locked.value = false
        solved = null
    }

    fun update(change: (AppSettings) -> AppSettings) = app.settings.update(change)

    fun setMode(mode: CameraMode) {
        if (mode == settings.value.mode || engine.recordingState.value != null || _merge.value != null) return
        if (mode != CameraMode.PRO) setManual(ManualControls())
        update { it.copy(mode = mode, flash = if (it.flash == FlashSetting.TORCH && !mode.isVideo) FlashSetting.AUTO else it.flash) }
    }

    fun flipCamera() {
        if (engine.recordingState.value != null || _merge.value != null) return
        setManual(ManualControls())
        update { it.copy(front = !it.front) }
    }

    // ---- live image taps ----

    private fun updateSamplers() {
        val s = settings.value
        processor.sample("stats", Sampling(160, 140, ::onStats))
        processor.sample("codes", if (s.scanCodes && s.mode == CameraMode.PHOTO) Sampling(960, 450, ::onCodeFrame) else null)
        val portrait = s.mode == CameraMode.PORTRAIT
        if (portrait && segmenter == null) segmenter = SubjectMask(live = true)
        processor.sample("mask", if (portrait) Sampling(320, 66, ::onMaskFrame) else null)
        if (!portrait) _personFound.value = false
        processor.sample("thumbs", if (looksOpen) Sampling(168, 600, ::onThumbFrame) else null)
    }

    fun setLooksOpen(open: Boolean) {
        looksOpen = open
        updateSamplers()
    }

    private fun onStats(frame: Raster) {
        lastSeen = frame
        val h = Histogram.of(frame)
        _histogram.value = h
        val m = _manual.value
        // Exactly one of the pair is pinned: solve the other one ourselves.
        if ((m.iso == null) == (m.shutterNs == null)) return
        val c = engine.caps.value
        val isoRange = c.iso ?: return
        val timeRange = c.shutterNs ?: return
        val r = engine.readout.value
        val now = solved ?: ((m.iso ?: r.iso) to (m.shutterNs ?: r.shutterNs))
        val k = loop.step(h.meanLinear, _ev.value)
        val next = if (m.iso != null) m.iso to timeRange.clamp((now.second * k).toLong().coerceAtMost(500_000_000L))
        else isoRange.clamp((now.first * k).toInt()) to m.shutterNs!!
        if (next == solved) return
        viewModelScope.launch {
            if (_manual.value != m) return@launch
            solved = next
            engine.applyManual(m, next)
        }
    }

    private fun onCodeFrame(frame: Raster) {
        if (!scanning.compareAndSet(false, true)) return
        viewModelScope.launch(worker) {
            try {
                val found = scanner.scan(frame)
                val now = SystemClock.elapsedRealtime()
                if (found != null) {
                    lastCodeAt = now
                    _code.value = found
                } else if (now - lastCodeAt > 3500) {
                    _code.value = null
                }
            } finally {
                scanning.set(false)
            }
        }
    }

    private fun onMaskFrame(frame: Raster) {
        val s = segmenter ?: return
        if (!segmenting.compareAndSet(false, true)) return
        viewModelScope.launch(worker) {
            try {
                val mask = s.find(frame)
                _personFound.value = mask != null
                // No person: treat everything as subject rather than blurring the whole view.
                processor.setMask(if (mask == null) ALL_SUBJECT.also { smoothMask = null } else steady(Matting.cut(frame, mask, 320).plane(frame)))
            } finally {
                segmenting.set(false)
            }
        }
    }

    /** Follows movement at once but averages out the flicker of a still outline. */
    private fun steady(now: com.bettercam.imaging.Plane): com.bettercam.imaging.Plane {
        val before = smoothMask?.takeIf { it.width == now.width && it.height == now.height }
        if (before != null) for (i in now.data.indices) {
            val change = now.data[i] - before.data[i]
            val follow = (0.35f + 1.6f * kotlin.math.abs(change)).coerceAtMost(1f)
            now.data[i] = before.data[i] + change * follow
        }
        smoothMask = now
        return now
    }

    private fun onThumbFrame(frame: Raster) {
        if (!previewing.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val side = minOf(frame.width, frame.height)
                val base = GeometryOps.resize(GeometryOps.crop(frame, (frame.width - side) / 2, (frame.height - side) / 2, side, side), 88, 88)
                _lookThumbs.value = (Looks.all + app.looks.customLooks.value).associate { look ->
                    val tile = base.copy()
                    thumbLut(look).apply(tile)
                    look.id to tile.toBitmap().asImageBitmap()
                }
            } finally {
                previewing.set(false)
            }
        }
    }

    private val thumbLuts = HashMap<String, com.bettercam.imaging.Lut3D>()
    private fun thumbLut(look: Look) = thumbLuts.getOrPut(look.id) {
        bakeColor(com.bettercam.imaging.ColorRecipe.NEUTRAL, look, 1f, app.looks.cube(look))
    }

    fun dismissCode() {
        _code.value = null
        lastCodeAt = 0
    }

    // ---- controls ----

    fun setManual(controls: ManualControls) {
        val before = _manual.value
        if (before == controls) return
        val r = engine.readout.value
        if (!controls.exposure) solved = null
        // Start from what the meter just used, so letting go of "auto" never makes the picture jump.
        else if (solved == null) solved = (r.iso.takeIf { it > 0 } ?: 100) to (r.shutterNs.takeIf { it > 0 } ?: 16_666_667L)
        solved = solved?.let { (controls.iso ?: it.first) to (controls.shutterNs ?: it.second) }
        _manual.value = controls
        engine.applyManual(controls, solved)
    }

    fun setEv(value: Float) {
        _ev.value = value
        engine.setExposureCompensation(value)
    }

    fun setZoom(ratio: Float) {
        zoomJob?.cancel()
        engine.setZoom(ratio)
    }

    /** Glides on a logarithmic scale, so 1x to 2x takes as long as 2x to 4x. */
    fun zoomTo(ratio: Float) {
        zoomJob?.cancel()
        zoomJob = viewModelScope.launch {
            val from = ln(engine.zoom.value)
            val to = ln(ratio)
            val start = SystemClock.uptimeMillis()
            while (true) {
                val t = ((SystemClock.uptimeMillis() - start) / 280f).coerceAtMost(1f)
                val eased = 1f - (1f - t) * (1f - t) * (1f - t)
                engine.setZoom(exp(from + (to - from) * eased))
                if (t >= 1f) break
                delay(16)
            }
        }
    }

    fun focus(point: MeteringPoint, hold: Boolean, onDone: (Boolean) -> Unit) {
        _locked.value = false
        setEv(0f)
        viewModelScope.launch {
            val ok = engine.focus(point, hold)
            if (hold) _locked.value = true
            onDone(ok)
        }
    }

    fun unlockFocus() {
        _locked.value = false
        setEv(0f)
        engine.releaseFocus()
    }

    fun setScreenFlash(flash: ImageCapture.ScreenFlash?) {
        screenFlash = flash
        applyFlash()
    }

    private fun applyFlash() {
        val s = settings.value
        engine.setTorch(s.flash == FlashSetting.TORCH)
        engine.setScreenFlash(screenFlash)
        val merged = s.mode == CameraMode.NIGHT
        val hasFlash = engine.caps.value.hasFlash
        val screen = s.front && !hasFlash && screenFlash != null
        val mode = when {
            merged || s.flash == FlashSetting.OFF || s.flash == FlashSetting.TORCH -> ImageCapture.FLASH_MODE_OFF
            screen -> if (s.flash == FlashSetting.ON || _dark.value) ImageCapture.FLASH_MODE_SCREEN else ImageCapture.FLASH_MODE_OFF
            s.flash == FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_AUTO
        }
        runCatching { engine.setFlash(mode) }.onFailure { Log.w(TAG, "Flash mode refused", it) }
    }

    // ---- shutter ----

    /** One entry point for the button, the volume keys and headset remotes. */
    fun shutter() {
        if (_countdown.value != null) {
            shutterJob?.cancel()
            _countdown.value = null
            return
        }
        if (engine.recordingState.value != null) {
            sound(MediaActionSound.STOP_VIDEO_RECORDING)
            engine.stopRecording()
            return
        }
        if (_series.value) {
            _series.value = false
            shutterJob?.cancel()
            return
        }
        if (shutterJob?.isActive == true) return
        shutterJob = viewModelScope.launch {
            for (left in settings.value.timerSeconds downTo 1) {
                _countdown.value = left
                delay(1000)
            }
            _countdown.value = null
            val s = settings.value
            if (s.mode.isVideo) record()
            else if (s.interval == 0) capture()
            else {
                _series.value = true
                try {
                    while (true) {
                        val start = SystemClock.elapsedRealtime()
                        capture()
                        delay((s.interval * 1000L - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(0))
                    }
                } finally {
                    _series.value = false
                }
            }
        }
    }

    private suspend fun capture() {
        val s = settings.value
        val h = _histogram.value
        val flashFires = s.flash == FlashSetting.ON || (s.flash == FlashSetting.AUTO && _dark.value)
        // Sensor data already holds more light than the phone's JPEG, so automatic HDR would only cost detail.
        val sensorData = engine.caps.value.raw && s.photoFormat(rawBroken.value) == PhotoFormat.RAW_JPEG
        val hdr = s.mode == CameraMode.PHOTO && s.format != PhotoFormat.ULTRA_HDR && !flashFires &&
            (s.hdr == HdrSetting.ON || (s.hdr == HdrSetting.AUTO && !sensorData && h != null && h.clippedHighlights > 0.02f))
        val kind = when {
            s.mode == CameraMode.NIGHT -> ShotKind.NIGHT
            s.mode == CameraMode.PORTRAIT -> ShotKind.PORTRAIT
            hdr -> ShotKind.HDR
            else -> ShotKind.SINGLE
        }
        applyFlash()
        val stops = if (kind == ShotKind.HDR) 1.5f else 0f
        try {
            val shots = when (kind) {
                ShotKind.NIGHT, ShotKind.HDR -> {
                    val count = if (kind == ShotKind.HDR) 4 else if (_dark.value) 10 else 6
                    _merge.value = MergeProgress(kind, 0f)
                    sound(MediaActionSound.SHUTTER_CLICK)
                    _blink.tryEmit(Unit)
                    engine.shootBurst(app.pipeline.inbox, count, stops, if (kind == ShotKind.HDR) 33_000_000L else 100_000_000L) {
                        _merge.value = MergeProgress(kind, it / count.toFloat())
                    }
                }
                else -> {
                    sound(MediaActionSound.SHUTTER_CLICK)
                    _blink.tryEmit(Unit)
                    if (s.mode == CameraMode.PRO && s.bracket > 0f && !_manual.value.exposure) {
                        // The correctly exposed one comes first, at the decisive moment. Positive steps are darker.
                        for (step in listOf(0f, -s.bracket, s.bracket)) submit(engine.shootBurst(app.pipeline.inbox, 1, step, 100_000_000L) {}, kind, s, 0f)
                        return
                    }
                    listOf(shootOne())
                }
            }
            submit(shots, kind, s, stops)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Capture failed", e)
            _messages.tryEmit(CameraMessage.CAPTURE_FAILED)
        } finally {
            _merge.value = null
        }
    }

    /** Some drivers list RAW but fail when asked for it. Such a camera gets one more try without. */
    private suspend fun shootOne(): ShotFile = try {
        engine.shoot(app.pipeline.inbox)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        val s = settings.value
        if (rawBroken.value || s.photoFormat(false) != PhotoFormat.RAW_JPEG || s.format == PhotoFormat.RAW_JPEG) throw e
        Log.w(TAG, "RAW failed, going on without it", e)
        rawBroken.value = true
        delay(1800)
        engine.shoot(app.pipeline.inbox)
    }

    private fun submit(shots: List<ShotFile>, kind: ShotKind, s: AppSettings, stops: Float, rapid: Boolean = false) = app.pipeline.submit(
        ShotJob(
            shots = shots, kind = kind, takenAt = System.currentTimeMillis(), aspect = s.aspect.ratio, mirror = s.front && s.mirrorSelfies,
            look = app.looks.byId(s.lookId), intensity = s.lookIntensity, style = styleRecipe(s.tone, s.warmth, s.contrast, s.saturation),
            aperture = s.aperture, stops = stops, quality = s.jpegQuality,
            finish = FinishChoice(
                natural = s.processing == Processing.NATURAL,
                developRaw = !rapid && s.processing == Processing.NATURAL && s.fromRaw,
                keepRaw = s.mode == CameraMode.PRO && s.format == PhotoFormat.RAW_JPEG,
                sharpness = s.sharpness, denoise = s.denoise,
                frame = s.frame, caption = s.frameDate, keepOriginal = s.saveOriginal && !rapid,
            ),
        ),
    )

    /** Rapid fire while the shutter is held. */
    fun startBurst() {
        val s = settings.value
        if ((s.mode != CameraMode.PHOTO && s.mode != CameraMode.PRO) || shutterJob?.isActive == true || burstJob?.isActive == true) return
        burstJob = viewModelScope.launch {
            _burst.value = 0
            burstHeld = true
            try {
                while (burstHeld && _burst.value < MAX_BURST) {
                    val shot = engine.shoot(app.pipeline.inbox)
                    submit(listOf(shot), ShotKind.SINGLE, s, 0f, rapid = true)
                    _burst.value++
                    _blink.tryEmit(Unit)
                    sound(MediaActionSound.SHUTTER_CLICK)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.tryEmit(CameraMessage.CAPTURE_FAILED)
            } finally {
                _burst.value = 0
            }
        }
    }

    /** The frame being exposed is still kept. */
    fun endBurst() {
        burstHeld = false
    }

    private suspend fun record() {
        val s = settings.value
        val audio = s.mode == CameraMode.VIDEO && s.microphone &&
            app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        sound(MediaActionSound.START_VIDEO_RECORDING)
        if (audio) delay(250) // Keeps the start chime out of the recording.
        val options = MediaStoreOutputOptions.Builder(app.contentResolver, app.media.videoCollection())
            .setContentValues(app.media.videoValues(app.media.fileName(if (s.mode == CameraMode.TIMELAPSE) "LAPSE" else "VID", "mp4")))
            .build()
        engine.startRecording(options, audio, if (s.mode == CameraMode.TIMELAPSE) s.timelapse else 1) { uri -> if (uri == null) _messages.tryEmit(CameraMessage.RECORDING_FAILED) }
    }

    private fun sound(which: Int) {
        // Some countries require the sound by law.
        val forced = Build.VERSION.SDK_INT >= 33 && MediaActionSound.mustPlayShutterSound()
        if (settings.value.shutterSound || forced) sounds.play(which)
    }

    override fun onCleared() {
        sounds.release()
        segmenter?.close()
        worker.close()
        engine.release()
        processor.release()
    }

    private companion object {
        const val TAG = "CameraViewModel"
        const val MAX_BURST = 60
        val ALL_SUBJECT = com.bettercam.imaging.Plane(1, 1, floatArrayOf(1f))
    }
}
