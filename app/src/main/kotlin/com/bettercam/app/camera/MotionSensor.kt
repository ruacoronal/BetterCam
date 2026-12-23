package com.bettercam.app.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How the phone is held. [roll] is degrees off the nearest upright or sideways position. */
data class Attitude(val quarter: Int = 0, val roll: Float = 0f, val flat: Boolean = false, val tiltX: Float = 0f, val tiltY: Float = 0f)

/** Drives the horizon line, rotating icons and photo orientation, even with system rotation locked. */
class MotionSensor(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val state = MutableStateFlow(Attitude())
    val attitude: StateFlow<Attitude> = state.asStateFlow()
    val available get() = sensor != null
    private var x = 0f
    private var y = 9.8f
    private var z = 0f

    fun start() {
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        x += (event.values[0] - x) * 0.3f
        y += (event.values[1] - y) * 0.3f
        z += (event.values[2] - z) * 0.3f
        val g = sqrt(x * x + y * y + z * z).coerceAtLeast(0.1f)
        val flat = abs(z) / g > 0.93f
        val previous = state.value
        if (flat) {
            state.value = Attitude(previous.quarter, 0f, true, x / g, y / g)
            return
        }
        // 0 upright, 90 when the phone's left edge is down (turned counter-clockwise).
        val angle = Math.toDegrees(atan2(x, y).toDouble()).toFloat()
        val offset = wrap(angle - previous.quarter * 90f)
        // Past 60 degrees switch, so holding at 45 does not flicker.
        val quarter = if (abs(offset) > 60f) ((Math.round(angle / 90f) % 4) + 4) % 4 else previous.quarter
        state.value = Attitude(quarter, wrap(angle - quarter * 90f), false)
    }

    private fun wrap(a: Float): Float {
        var v = a % 360f
        if (v > 180f) v -= 360f
        if (v < -180f) v += 360f
        return v
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

/** Counter-clockwise quarter turns of the phone to the matching display rotation constant. */
val Attitude.surfaceRotation: Int
    get() = when (quarter) {
        1 -> Surface.ROTATION_90
        2 -> Surface.ROTATION_180
        3 -> Surface.ROTATION_270
        else -> Surface.ROTATION_0
    }
