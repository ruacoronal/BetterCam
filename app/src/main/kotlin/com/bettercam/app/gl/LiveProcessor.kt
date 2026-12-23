package com.bettercam.app.gl

import android.annotation.SuppressLint
import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.bettercam.imaging.DetailRecipe
import com.bettercam.imaging.Finish
import com.bettercam.imaging.Lut3D
import com.bettercam.imaging.Plane
import com.bettercam.imaging.Raster
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor

/** What the live image should look like. Immutable, so the UI can hand it over from any thread. */
data class LiveLook(
    val lut: Lut3D = Lut3D.IDENTITY,
    val detail: DetailRecipe = DetailRecipe(),
    /** Long side divided by short side of the final photo; the vignette is centred on that crop. */
    val aspect: Float = 4f / 3f,
    val zebra: Boolean = false,
    val peaking: Boolean = false,
    val falseColour: Boolean = false,
    /** Portrait blur radius as a share of the long side; 0 switches it off. */
    val blur: Float = 0f,
    val peakingColour: Int = 0xFF3B30,
    val zebraFrom: Float = 0.95f,
)

/** A small upright copy of the unfiltered camera image, delivered on the GL thread. */
class Sampling(val longSide: Int, val intervalMs: Long, val onFrame: (Raster) -> Unit) {
    internal var last = 0L
}

/** Turns camera time into time-lapse time and picks the frames that make a 30 fps clip. */
class LapseClock(private val speed: Int) {
    var paused = false
    private var start = -1L
    private var input = 0L
    private var clip = 0L
    private var last = -1L

    /** The time stamp for the frame taken at [time], or null when the clip does not need it. */
    fun stamp(time: Long): Long? {
        if (start < 0) start = time else if (!paused) clip += time - input
        input = time
        val at = clip / speed
        if (paused || last >= 0 && at - last < FRAME_NS) return null
        last = at
        return start + at
    }

    private companion object { const val FRAME_NS = 1_000_000_000L / 30 }
}

/** Draws every camera frame to the preview and, while recording, to the encoder. */
class LiveProcessor : SurfaceProcessor {
    private val thread = HandlerThread("bettercam-gl").apply { start() }
    private val handler = Handler(thread.looper)
    val executor = Executor { task -> if (!handler.post(task)) Log.w(TAG, "GL thread is gone") }

    private class Input(val texture: SurfaceTexture, val surface: Surface, val textureId: Int)
    private class Output(val target: SurfaceOutput, val surface: EGLSurface) {
        val isVideo get() = target.targets and CameraEffect.VIDEO_CAPTURE != 0 && target.targets and CameraEffect.PREVIEW == 0
    }

    // Everything below is confined to the GL thread.
    private var egl: Egl? = null
    private lateinit var main: Program
    private lateinit var copy: Program
    private lateinit var glowSource: Program
    private lateinit var blur: Program
    private var input: Input? = null
    private val outputs = ArrayList<Output>()
    private var lutTexture = 0
    private var maskTexture = 0
    private var uploaded: Lut3D? = null
    private var glowA: Target? = null
    private var glowB: Target? = null
    private var pendingMask: Plane? = null
    private val samples = HashMap<String, Sampling>()
    private var sampleTarget: Target? = null
    private var sampleBuffer: ByteBuffer? = null
    private val textureMatrix = FloatArray(16)
    private val outputMatrix = FloatArray(16)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    @Volatile var look = LiveLook()
    private var lapse: LapseClock? = null

    /** Called when the first frame of a camera is on screen, and once more after each [expectFrame]. */
    @Volatile var onFirstFrame: (() -> Unit)? = null
    private var announced = false

    /** When the camera last sent a frame, in [SystemClock.elapsedRealtime] time. */
    @Volatile var lastFrameAt = 0L
        private set

    /** CameraX may keep its surfaces while the camera is paused, so coming back does not always bring a new input. */
    fun expectFrame() = post { announced = false }

    fun setMask(mask: Plane?) = post { pendingMask = mask }

    /** Registers or, with null, removes a consumer of small frames. */
    fun sample(key: String, sampling: Sampling?) = post {
        if (sampling == null) samples.remove(key) else samples[key] = sampling
    }

    private fun post(block: () -> Unit) {
        handler.post {
            try {
                block()
            } catch (e: RuntimeException) {
                Log.e(TAG, "GL task failed", e)
            }
        }
    }

    private fun gl(): Egl = egl ?: Egl().also {
        main = Program(Shaders.VERTEX, Shaders.MAIN)
        copy = Program(Shaders.VERTEX, Shaders.COPY)
        glowSource = Program(Shaders.VERTEX, Shaders.GLOW_SOURCE)
        blur = Program(Shaders.VERTEX, Shaders.BLUR)
        val ids = IntArray(2)
        GLES30.glGenTextures(2, ids, 0)
        lutTexture = ids[0]
        maskTexture = ids[1]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTexture)
        linearClamp(GLES30.GL_TEXTURE_2D)
        uploadMask(Plane(1, 1, floatArrayOf(1f)))
        egl = it
    }

    override fun onInputSurface(request: SurfaceRequest) {
        val gl = try {
            gl()
        } catch (e: RuntimeException) {
            Log.e(TAG, "GL is unavailable", e)
            request.willNotProvideSurface()
            return
        }
        gl.makeIdle()
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        linearClamp(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val texture = SurfaceTexture(ids[0])
        texture.setDefaultBufferSize(request.resolution.width, request.resolution.height)
        val fresh = Input(texture, Surface(texture), ids[0])
        input = fresh
        announced = false
        texture.setOnFrameAvailableListener({ if (input === fresh) draw(fresh) }, handler)
        request.provideSurface(fresh.surface, executor) {
            if (input === fresh) input = null
            fresh.texture.setOnFrameAvailableListener(null)
            fresh.texture.release()
            fresh.surface.release()
            egl?.makeIdle()
            GLES30.glDeleteTextures(1, intArrayOf(fresh.textureId), 0)
        }
    }

    override fun onOutputSurface(output: SurfaceOutput) {
        val gl = try {
            gl()
        } catch (e: RuntimeException) {
            output.close()
            return
        }
        val surface = output.getSurface(executor) {
            outputs.filter { it.target === output }.forEach { gl.destroy(it.surface) }
            outputs.removeAll { it.target === output }
            output.close()
        }
        val window = gl.window(surface)
        if (window == null) output.close() else outputs += Output(output, window)
    }

    private fun draw(source: Input) {
        val gl = egl ?: return
        val look = look
        try {
            gl.makeIdle()
            source.texture.updateTexImage()
            lastFrameAt = SystemClock.elapsedRealtime()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Dropped a frame", e)
            return
        }
        source.texture.getTransformMatrix(textureMatrix)
        pendingMask?.let(::uploadMask)
        pendingMask = null
        uploadLut(look.lut)
        val glow = look.detail.hasGlow
        if (glow) renderGlow(source)

        for (output in outputs) {
            var time = source.texture.timestamp
            val clock = lapse
            if (output.isVideo && clock != null) time = clock.stamp(time) ?: continue
            if (!gl.makeCurrent(output.surface)) continue
            output.target.updateTransformMatrix(outputMatrix, textureMatrix)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            val w = output.target.size.width
            val h = output.target.size.height
            GLES30.glViewport(0, 0, w, h)
            drawMain(source, look, w, h, glow, output.isVideo, time)
            gl.swap(output.surface, time)
        }
        val preview = outputs.firstOrNull { !it.isVideo } ?: return
        gl.makeIdle()
        preview.target.updateTransformMatrix(outputMatrix, textureMatrix)
        readSamples(source, preview)
        if (!announced) {
            announced = true
            onFirstFrame?.invoke()
        }
    }

    private fun drawMain(source: Input, look: LiveLook, w: Int, h: Int, glow: Boolean, isVideo: Boolean, time: Long) {
        val d = look.detail
        main.use()
        bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, source.textureId)
        bind(1, GLES30.GL_TEXTURE_3D, lutTexture)
        bind(2, GLES30.GL_TEXTURE_2D, if (glow) glowA!!.texture else maskTexture)
        bind(3, GLES30.GL_TEXTURE_2D, maskTexture)
        main.set("uFrame", 0)
        main.set("uLut", 1)
        main.set("uGlow", 2)
        main.set("uMask", 3)
        main.set("uTexMatrix", outputMatrix)
        main.set("uLutSize", look.lut.size.toFloat())
        main.set("uSize", w.toFloat(), h.toFloat())
        val frame = maxOf(w, h).toFloat() / minOf(w, h)
        val long = if (!isVideo && frame > look.aspect) look.aspect / frame else 1f
        val short = if (!isVideo && frame < look.aspect) frame / look.aspect else 1f
        main.set("uVisible", if (w >= h) long else short, if (w >= h) short else long)
        main.set("uVignette", d.vignette)
        main.set("uGrain", d.grain)
        main.set("uGrainCell", Finish.grainCell(w, h, d.grainSize))
        // Film grain changes from frame to frame.
        main.set("uGrainSeed", ((time / 33_000_000L) % 997).toFloat())
        main.set("uBloom", d.bloom)
        main.set("uHalation", d.halation)
        main.set("uLeak", d.leak)
        main.set("uPeak", (look.peakingColour ushr 16 and 0xFF) / 255f, (look.peakingColour ushr 8 and 0xFF) / 255f, (look.peakingColour and 0xFF) / 255f)
        main.set("uZebra", look.zebraFrom)
        main.set("uBlur", if (isVideo) 0f else look.blur)
        val assist = (if (look.zebra) 1 else 0) or (if (look.peaking) 2 else 0) or (if (look.falseColour) 4 else 0)
        main.set("uAssist", if (isVideo) 0 else assist)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    /** Rendered in the camera's own texture space, so every output can sample it with its own matrix. */
    private fun renderGlow(source: Input) {
        val a = glowA ?: Target(256, 256).also { glowA = it }
        val b = glowB ?: Target(256, 256).also { glowB = it }
        a.bind()
        glowSource.use()
        bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, source.textureId)
        glowSource.set("uFrame", 0)
        glowSource.set("uTexMatrix", identity)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        blur.use()
        blur.set("uImage", 0)
        for (radius in floatArrayOf(1f, 2f)) {
            b.bind()
            bind(0, GLES30.GL_TEXTURE_2D, a.texture)
            blur.set("uStep", radius / 256f, 0f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            a.bind()
            bind(0, GLES30.GL_TEXTURE_2D, b.texture)
            blur.set("uStep", 0f, radius / 256f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun readSamples(source: Input, preview: Output) {
        val now = SystemClock.elapsedRealtime()
        for (sampling in samples.values.toList()) {
            if (now - sampling.last < sampling.intervalMs) continue
            sampling.last = now
            val size = preview.target.size
            val scale = sampling.longSide.toFloat() / maxOf(size.width, size.height)
            val w = (size.width * scale).toInt().coerceAtLeast(2) and 1.inv()
            val h = (size.height * scale).toInt().coerceAtLeast(2) and 1.inv()
            val target = sampleTarget?.takeIf { it.width == w && it.height == h }
                ?: Target(w, h).also { sampleTarget?.release(); sampleTarget = it }
            target.bind()
            copy.use()
            bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, source.textureId)
            copy.set("uFrame", 0)
            copy.set("uTexMatrix", outputMatrix)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            val bytes = sampleBuffer?.takeIf { it.capacity() >= w * h * 4 }
                ?: ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.LITTLE_ENDIAN).also { sampleBuffer = it }
            bytes.clear()
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            val abgr = IntArray(w * h)
            bytes.asIntBuffer().get(abgr)
            // GL rows run bottom-up.
            val out = Raster(w, h)
            for (y in 0 until h) for (x in 0 until w) {
                val p = abgr[(h - 1 - y) * w + x]
                out.pixels[y * w + x] = (0xFF shl 24) or (p and 0xFF shl 16) or (p and 0xFF00) or (p ushr 16 and 0xFF)
            }
            sampling.onFrame(out)
        }
    }

    private fun uploadLut(lut: Lut3D) {
        if (uploaded === lut) return
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexture)
        linearClamp(GLES30.GL_TEXTURE_3D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, lut.size, lut.size, lut.size, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(lut.toRgba8()))
        uploaded = lut
    }

    /** The mask arrives top-down; GL wants it bottom-up. */
    private fun uploadMask(mask: Plane) {
        val bytes = ByteArray(mask.width * mask.height)
        for (y in 0 until mask.height) for (x in 0 until mask.width) {
            bytes[(mask.height - 1 - y) * mask.width + x] = (mask[x, y] * 255f).toInt().coerceIn(0, 255).toByte()
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTexture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, mask.width, mask.height, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(bytes))
    }

    private fun bind(unit: Int, target: Int, texture: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(target, texture)
    }

    /** From here on video frames are kept at 1/[speed] of real time; 1 goes back to normal. */
    fun startLapse(speed: Int) = post { lapse = if (speed > 1) LapseClock(speed) else null }
    fun pauseLapse(paused: Boolean) = post { lapse?.paused = paused }

    /** Runs after CameraX has returned its surfaces, which it does through the same queue. */
    fun release() {
        handler.postDelayed({
            egl?.release()
            egl = null
            thread.quitSafely()
        }, 1000)
    }

    private companion object {
        const val TAG = "LiveProcessor"
    }
}

/**
 * Asks CameraX for one surface per use case. The public constructor shares a single surface between preview and
 * recording, which would put zebra and focus peaking into the video and leave no way to compress a time-lapse.
 * This constructor is marked as internal to CameraX: check video and time-lapse again after every CameraX update.
 */
@SuppressLint("RestrictedApi")
class LiveEffect(processor: LiveProcessor) : CameraEffect(
    PREVIEW or VIDEO_CAPTURE, OUTPUT_OPTION_ONE_FOR_EACH_TARGET, TRANSFORMATION_ARBITRARY,
    processor.executor, processor, { Log.e("LiveEffect", "Effect failed", it) },
)
