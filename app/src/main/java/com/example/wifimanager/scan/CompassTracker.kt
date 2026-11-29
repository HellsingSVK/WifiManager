package com.example.wifimanager.scan

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Smer telefónu voči severu cez TYPE_ROTATION_VECTOR (0° = sever, 90° = východ). */
class CompassTracker(context: Context) : SensorEventListener {
    private val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private var callback: ((Float) -> Unit)? = null
    private var sinF = 0f
    private var cosF = 1f
    private var first = true
    private val rot = FloatArray(9)
    private val remapped = FloatArray(9)
    private val ori = FloatArray(3)

    val available get() = sensor != null

    fun start(onHeading: (Float) -> Unit) {
        stop()
        callback = onHeading
        first = true
        sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        sm.unregisterListener(this)
        callback = null
    }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        // telefón naležato (obrazovkou hore) vs. držaný zvislo
        val flat = abs(rot[8]) > 0.5f
        val m = if (flat) rot else {
            SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
            remapped
        }
        SensorManager.getOrientation(m, ori)
        val a = ori[0]                                   // azimut v radiánoch
        if (first) { sinF = sin(a); cosF = cos(a); first = false }
        else {                                            // kruhový low-pass filter
            sinF += 0.2f * (sin(a) - sinF)
            cosF += 0.2f * (cos(a) - cosF)
        }
        val deg = Math.toDegrees(atan2(sinF, cosF).toDouble()).toFloat()
        callback?.invoke((deg + 360f) % 360f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
