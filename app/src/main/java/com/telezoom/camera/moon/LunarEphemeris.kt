package com.telezoom.camera.moon

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Location- and time-aware astronomical snapshot of the Moon computed
 * for a specific observer latitude, longitude, and UTC epoch timestamp.
 */
data class LunarSnapshot(
    val epochMillis: Long,
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val isLocationExact: Boolean,
    /** Altitude above horizon in degrees [-90, +90]. Positive means Moon is visible above horizon. */
    val altitudeDeg: Double,
    /** Compass azimuth in degrees [0, 360): 0 = N, 90 = E, 180 = S, 270 = W. */
    val azimuthDeg: Double,
    /** Illuminated fraction [0.0, 1.0]. 0 = New Moon, 1 = Full Moon. */
    val illuminationFraction: Double,
    /** Lunar age in days within the synodic month [0, 29.53]. */
    val ageDays: Double,
    /** Signed elongation proxy: true when waxing (New -> Full), false when waning (Full -> New). */
    val isWaxing: Boolean,
    /** Phase angle i in degrees [0, 180]: 0 = Full Moon, 180 = New Moon, 90 = Quarter. */
    val phaseAngleDeg: Double,
    /** Position angle of the Moon's bright limb as seen in the observer's sky (radians, 0 = up, +CW). */
    val brightLimbScreenAngleRad: Double,
    /** Screen clockwise roll of the lunar north pole relative to observer zenith (radians). */
    val parallacticScreenAngleRad: Double = 0.0,
    /** Approximate Earth–Moon center distance in kilometers. */
    val distanceKm: Double,
    /** Apparent angular diameter in arcminutes (~29.3' to 33.5'). */
    val angularDiameterArcmin: Double,
    /** Human-readable phase name (e.g., "Waxing Gibbous"). */
    val phaseName: String
) {
    val isAboveHorizon: Boolean get() = altitudeDeg > 0.0
    val illuminationPercent: Int get() = (illuminationFraction * 100.0).toInt().coerceIn(0, 100)
}

/**
 * Self-contained astronomical ephemeris (Jean Meeus low-order lunar/solar series)
 * accurate to ~0.5°–1.0° for Moon Alt/Az, phase, illumination, distance, and sky tilt.
 */
object LunarEphemeris {

    private const val SYNODIC_MONTH_DAYS = 29.530588853
    private const val DEG_TO_RAD = PI / 180.0
    private const val RAD_TO_DEG = 180.0 / PI

    fun compute(
        epochMillis: Long,
        latitudeDeg: Double,
        longitudeDeg: Double,
        isLocationExact: Boolean = true
    ): LunarSnapshot {
        val jd = epochMillis / 86_400_000.0 + 2_440_587.5
        val d = jd - 2_451_545.0 // Days since J2000.0
        val t = d / 36_525.0

        // --- Solar ecliptic longitude (low-precision Meeus) ---
        val sunMeanLonDeg = normalizeDeg(280.46646 + 0.9856474 * d)
        val sunMeanAnomDeg = normalizeDeg(357.52911 + 0.98560028 * d)
        val sunMRad = sunMeanAnomDeg * DEG_TO_RAD
        val sunEqCenterDeg = (1.914602 - 0.004817 * t) * sin(sunMRad) +
            0.019993 * sin(2.0 * sunMRad)
        val sunLonDeg = normalizeDeg(sunMeanLonDeg + sunEqCenterDeg)
        val sunLonRad = sunLonDeg * DEG_TO_RAD

        // --- Lunar ecliptic coordinates (principal periodic terms, Meeus Ch. 47) ---
        val moonL0 = normalizeDeg(218.3164477 + 13.17639648 * d)
        val moonM = normalizeDeg(134.9633964 + 13.06499295 * d)
        val moonF = normalizeDeg(93.2720950 + 13.22935024 * d)
        val moonD = normalizeDeg(297.8501921 + 12.19074912 * d)

        val l0R = moonL0 * DEG_TO_RAD
        val mR = moonM * DEG_TO_RAD
        val fR = moonF * DEG_TO_RAD
        val dR = moonD * DEG_TO_RAD

        val moonLonDeg = normalizeDeg(
            moonL0 +
                6.288774 * sin(mR) +
                1.274027 * sin(2.0 * dR - mR) +
                0.658314 * sin(2.0 * dR) +
                0.213618 * sin(2.0 * mR) -
                0.185116 * sin(sunMRad) -
                0.114332 * sin(2.0 * fR) +
                0.058793 * sin(2.0 * dR - 2.0 * mR) +
                0.057066 * sin(2.0 * dR - sunMRad - mR)
        )
        val moonLatDeg = 5.128122 * sin(fR) +
            0.280602 * sin(mR + fR) +
            0.277693 * sin(mR - fR) +
            0.173237 * sin(2.0 * dR - fR) +
            0.055413 * sin(2.0 * dR - mR + fR) +
            0.046271 * sin(2.0 * dR - mR - fR)

        val distanceKm = 385_000.56 -
            20_905.355 * cos(mR) -
            3_699.111 * cos(2.0 * dR - mR) -
            2_955.968 * cos(2.0 * dR) -
            569.925 * cos(2.0 * mR)

        // Mean obliquity of the ecliptic.
        val epsRad = (23.439291 - 0.0130042 * t) * DEG_TO_RAD

        // --- Convert lunar ecliptic -> equatorial (RA, Dec) ---
        val mLonR = moonLonDeg * DEG_TO_RAD
        val mLatR = moonLatDeg * DEG_TO_RAD
        val raMoonRad = atan2(
            sin(mLonR) * cos(epsRad) - (sin(mLatR) / cos(mLatR)) * sin(epsRad),
            cos(mLonR)
        )
        val decMoonRad = asin(
            (sin(mLatR) * cos(epsRad) + cos(mLatR) * sin(epsRad) * sin(mLonR)).coerceIn(-1.0, 1.0)
        )

        // --- Convert solar ecliptic -> equatorial (RA, Dec) ---
        val raSunRad = atan2(sin(sunLonRad) * cos(epsRad), cos(sunLonRad))
        val decSunRad = asin((sin(epsRad) * sin(sunLonRad)).coerceIn(-1.0, 1.0))

        // --- Horizontal coordinates (Altitude, Azimuth) for observer lat/lon ---
        val latRad = latitudeDeg.coerceIn(-89.9, 89.9) * DEG_TO_RAD
        val gmstDeg = normalizeDeg(280.46061837 + 360.98564736629 * d)
        val lstDeg = normalizeDeg(gmstDeg + longitudeDeg)
        val hourAngleRad = normalizeDeg(lstDeg - raMoonRad * RAD_TO_DEG) * DEG_TO_RAD

        val sinAlt = (sin(latRad) * sin(decMoonRad) + cos(latRad) * cos(decMoonRad) * cos(hourAngleRad))
            .coerceIn(-1.0, 1.0)
        val altRad = asin(sinAlt)

        val yAz = -sin(hourAngleRad) * cos(decMoonRad)
        val xAz = sin(decMoonRad) * cos(latRad) - cos(decMoonRad) * sin(latRad) * cos(hourAngleRad)
        val azimuthDeg = normalizeDeg(atan2(yAz, xAz) * RAD_TO_DEG)

        // --- Phase elongation, illumination fraction, and age ---
        val elongationDeg = normalizeDeg(moonLonDeg - sunLonDeg)
        val isWaxing = elongationDeg <= 180.0
        val ageDays = (elongationDeg / 360.0) * SYNODIC_MONTH_DAYS

        // Geocentric elongation cosine including lunar ecliptic latitude.
        val cosPsi = (sin(decSunRad) * sin(decMoonRad) +
            cos(decSunRad) * cos(decMoonRad) * cos(raSunRad - raMoonRad)).coerceIn(-1.0, 1.0)
        val psiRad = acos(cosPsi)
        // Phase angle i (0° = Full, 180° = New).
        val phaseAngleRad = PI - psiRad
        val illumination = ((1.0 + cos(phaseAngleRad)) * 0.5).coerceIn(0.0, 1.0)

        // --- Position angle of bright limb (chi) minus parallactic angle (q) ---
        // Gives the exact clock angle of the lit lunar limb relative to the observer's zenith (UP).
        val chiRad = atan2(
            cos(decSunRad) * sin(raSunRad - raMoonRad),
            sin(decSunRad) * cos(decMoonRad) - cos(decSunRad) * sin(decMoonRad) * cos(raSunRad - raMoonRad)
        )
        val parallacticRad = atan2(
            sin(hourAngleRad),
            (sin(latRad) / cos(latRad)) * cos(decMoonRad) - sin(decMoonRad) * cos(hourAngleRad)
        )
        // Screen angle where 0 = UP (zenith), +PI/2 = RIGHT, -PI/2 = LEFT.
        // Because celestial east is LEFT in the sky facing south, screen CW angle is -(chi - q).
        val screenBrightLimbAngleRad = normalizeSignedRad(-(chiRad - parallacticRad))

        // Angular diameter in arcminutes from mean radius 1737.4 km.
        val angularDiameterRad = 2.0 * asin((1737.4 / distanceKm).coerceIn(-1.0, 1.0))
        val angularDiameterArcmin = angularDiameterRad * RAD_TO_DEG * 60.0

        val phaseName = classifyPhase(ageDays, illumination)

        return LunarSnapshot(
            epochMillis = epochMillis,
            latitudeDeg = latitudeDeg,
            longitudeDeg = longitudeDeg,
            isLocationExact = isLocationExact,
            altitudeDeg = altRad * RAD_TO_DEG,
            azimuthDeg = azimuthDeg,
            illuminationFraction = illumination,
            ageDays = ageDays,
            isWaxing = isWaxing,
            phaseAngleDeg = phaseAngleRad * RAD_TO_DEG,
            brightLimbScreenAngleRad = screenBrightLimbAngleRad,
            parallacticScreenAngleRad = normalizeSignedRad(parallacticRad),
            distanceKm = distanceKm,
            angularDiameterArcmin = angularDiameterArcmin,
            phaseName = phaseName
        )
    }

    /**
     * Angular separation in degrees between two Alt/Az pointing directions [0, 180].
     */
    fun angularSeparationDeg(
        alt1Deg: Double,
        az1Deg: Double,
        alt2Deg: Double,
        az2Deg: Double
    ): Double {
        val a1 = alt1Deg * DEG_TO_RAD
        val a2 = alt2Deg * DEG_TO_RAD
        val dAz = (az1Deg - az2Deg) * DEG_TO_RAD
        val cosSep = (sin(a1) * sin(a2) + cos(a1) * cos(a2) * cos(dAz)).coerceIn(-1.0, 1.0)
        return acos(cosSep) * RAD_TO_DEG
    }

    /**
     * Shortest signed azimuth turn in degrees (-180, +180]: positive = turn right (clockwise).
     */
    fun signedAzimuthDeltaDeg(fromAzDeg: Double, toAzDeg: Double): Double {
        var delta = (toAzDeg - fromAzDeg) % 360.0
        if (delta > 180.0) delta -= 360.0
        if (delta <= -180.0) delta += 360.0
        return delta
    }

    /**
     * Rough longitude fallback derived from system timezone offset when location permission is denied.
     */
    fun approximateLongitudeFromOffsetMs(rawOffsetMs: Int): Double {
        return ((rawOffsetMs / 3_600_000.0) * 15.0).coerceIn(-180.0, 180.0)
    }

    /**
     * Compass cardinal string (N, NE, E, SE, S, SW, W, NW) for an azimuth in degrees.
     */
    fun compassLabel(azimuthDeg: Double): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = floor(((normalizeDeg(azimuthDeg) + 22.5) % 360.0) / 45.0).toInt()
        return dirs[idx.coerceIn(0, dirs.lastIndex)]
    }

    private fun classifyPhase(ageDays: Double, illumination: Double): String = when {
        illumination < 0.03 -> "New Moon"
        illumination > 0.97 -> "Full Moon"
        ageDays < 6.4 -> "Waxing Crescent"
        ageDays < 8.4 -> "First Quarter"
        ageDays < 14.8 -> "Waxing Gibbous"
        ageDays < 21.1 -> "Waning Gibbous"
        ageDays < 23.1 -> "Last Quarter"
        else -> "Waning Crescent"
    }

    fun normalizeDeg(deg: Double): Double {
        var r = deg % 360.0
        if (r < 0.0) r += 360.0
        return r
    }

    private fun normalizeSignedRad(rad: Double): Double {
        var r = rad % (2.0 * PI)
        if (r > PI) r -= 2.0 * PI
        if (r <= -PI) r += 2.0 * PI
        return r
    }

    /**
     * Quick sanity helper for estimating apparent lunar pixel radius from frame size & zoom.
     */
    fun expectedMoonRadiusFraction(angularDiameterArcmin: Double, totalZoom: Float): Float {
        // Typical phone main camera vertical FOV ~65° (~3900 arcmin).
        val baseFraction = (angularDiameterArcmin / 3900.0).toFloat() * 0.5f
        return (baseFraction * totalZoom.coerceAtLeast(1f)).coerceIn(0.015f, 0.45f)
    }

    /** Avoid unused warning while documenting helper symmetry. */
    @Suppress("unused")
    fun safeSqrt(v: Double): Double = sqrt(abs(v))
}
