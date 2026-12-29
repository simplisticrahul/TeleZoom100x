package com.telezoom.camera.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Provides smoothed horizon level angle from the accelerometer and subtle
 * gyroscope-based micro-jitter compensation when Zoom Lock is enabled at high magnification.
 */
class MotionStabilizer(context: Context) : SensorEventListener {

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private var smoothedLevelDeg = 0f
    private var lastGyroTimestampNs = 0L
    private var offsetX = 0f
    private var offsetY = 0f

    private var onLevelChanged: ((Float) -> Unit)? = null
    private var onJitterOffset: ((Float, Float) -> Unit)? = null

    fun start(
        onLevelChanged: (Float) -> Unit,
        onJitterOffset: (Float, Float) -> Unit
    ) {
        this.onLevelChanged = onLevelChanged
        this.onJitterOffset = onJitterOffset
        lastGyroTimestampNs = 0L
        offsetX = 0f
        offsetY = 0f

        accelerometer?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        gyroscope?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager?.unregisterListener(this)
        onLevelChanged = null
        onJitterOffset = null
        offsetX = 0f
        offsetY = 0f
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                // Skip level angle when phone is lying nearly flat.
                val inPlaneMag = hypot(ax.toDouble(), ay.toDouble()).toFloat()
                if (inPlaneMag > 2.5f || kotlin.math.abs(az) < 8.5f) {
                    val rawDeg = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
                    val normalized = rawDeg.coerceIn(-45f, 45f)
                    smoothedLevelDeg = smoothedLevelDeg * 0.82f + normalized * 0.18f
                    onLevelChanged?.invoke(smoothedLevelDeg)
                }
            }

            Sensor.TYPE_GYROSCOPE -> {
                val ts = event.timestamp
                if (lastGyroTimestampNs != 0L) {
                    val dt = ((ts - lastGyroTimestampNs) * 1e-9f).coerceIn(0f, 0.05f)
                    // High-pass leaky integrator counters quick hand tremors while letting intentional pans follow.
                    val gx = event.values[0] // pitch rate (rad/s)
                    val gy = event.values[1] // yaw rate (rad/s)
                    offsetX = (offsetX * 0.86f + gy * dt * 2.2f).coerceIn(-0.18f, 0.18f)
                    offsetY = (offsetY * 0.86f + gx * dt * 2.2f).coerceIn(-0.18f, 0.18f)
                    onJitterOffset?.invoke(offsetX, offsetY)
                }
                lastGyroTimestampNs = ts
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
