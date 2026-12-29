package com.telezoom.camera.moon

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import java.util.TimeZone
import kotlin.math.asin

data class ObserverLocation(
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val isExact: Boolean
)

data class CameraSkyPointing(
    val azimuthDeg: Double,
    val altitudeDeg: Double
)

/**
 * Provides device GPS/network location (via platform [LocationManager], no Play Services required)
 * and real-time rear-camera optical axis pointing direction (Azimuth & Altitude) using the
 * rotation vector sensor.
 */
class LocationAndSkyProvider(context: Context) : SensorEventListener {

    private val appContext = context.applicationContext
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val sensorManager =
        appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationVector = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    private var smoothedAzimuthDeg: Double? = null
    private var smoothedAltitudeDeg: Double? = null

    private var onPointingChanged: ((CameraSkyPointing) -> Unit)? = null
    private var locationListener: LocationListener? = null

    fun fallbackLocation(): ObserverLocation {
        val offsetMs = TimeZone.getDefault().getOffset(System.currentTimeMillis())
        return ObserverLocation(
            latitudeDeg = 20.0,
            longitudeDeg = LunarEphemeris.approximateLongitudeFromOffsetMs(offsetMs),
            isExact = false
        )
    }

    @SuppressLint("MissingPermission")
    fun resolveBestLocation(onLocation: (ObserverLocation) -> Unit) {
        val lm = locationManager ?: run {
            onLocation(fallbackLocation())
            return
        }
        try {
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (p in providers) {
                if (!runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)) continue
                val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
                if (best == null || loc.time > best.time) {
                    best = loc
                }
            }
            if (best != null) {
                onLocation(ObserverLocation(best.latitude, best.longitude, isExact = true))
            } else {
                onLocation(fallbackLocation())
            }

            // Listen for a fresh fix while camera is active (throttled for battery).
            stopLocationUpdates()
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    onLocation(ObserverLocation(location.latitude, location.longitude, isExact = true))
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
            }
            locationListener = listener
            for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
                if (runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)) {
                    runCatching {
                        lm.requestLocationUpdates(p, 60_000L, 500f, listener, Looper.getMainLooper())
                    }
                }
            }
        } catch (_: SecurityException) {
            onLocation(fallbackLocation())
        }
    }

    fun stopLocationUpdates() {
        val listener = locationListener ?: return
        runCatching { locationManager?.removeUpdates(listener) }
        locationListener = null
    }

    fun startCompass(onPointing: (CameraSkyPointing) -> Unit) {
        onPointingChanged = onPointing
        rotationVector?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stopCompass() {
        sensorManager?.unregisterListener(this)
        onPointingChanged = null
        smoothedAzimuthDeg = null
        smoothedAltitudeDeg = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        // Rear camera looks along device -Z; remap so holding portrait phone upright maps
        // optical axis directly to azimuth (0=N, 90=E) and altitude (-90=nadir, +90=zenith).
        SensorManager.remapCoordinateSystem(
            rotationMatrix,
            SensorManager.AXIS_X,
            SensorManager.AXIS_Z,
            remappedMatrix
        )
        SensorManager.getOrientation(remappedMatrix, orientation)

        val rawAz = LunarEphemeris.normalizeDeg(Math.toDegrees(orientation[0].toDouble()))
        // Rear camera optical axis pitch in remapped frame: negative of third basis component.
        val nzWorld = -rotationMatrix[8].toDouble().coerceIn(-1.0, 1.0)
        val rawAlt = Math.toDegrees(asin(nzWorld)).coerceIn(-90.0, 90.0)

        val prevAz = smoothedAzimuthDeg
        val prevAlt = smoothedAltitudeDeg
        val nextAz = if (prevAz == null) rawAz else {
            val delta = LunarEphemeris.signedAzimuthDeltaDeg(prevAz, rawAz)
            LunarEphemeris.normalizeDeg(prevAz + delta * 0.22)
        }
        val nextAlt = if (prevAlt == null) rawAlt else prevAlt * 0.78 + rawAlt * 0.22

        smoothedAzimuthDeg = nextAz
        smoothedAltitudeDeg = nextAlt
        onPointingChanged?.invoke(CameraSkyPointing(nextAz, nextAlt))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
