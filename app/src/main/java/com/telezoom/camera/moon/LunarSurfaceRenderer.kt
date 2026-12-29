package com.telezoom.camera.moon

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Equirectangular lunar surface data (NASA LRO color mosaic + LOLA laser-altimeter DEM),
 * centered at 0° selenographic longitude (Earth-facing near side), north-up.
 */
data class LunarTextureSet(
    val colorPixels: IntArray,
    val demLuma: FloatArray,
    val width: Int,
    val height: Int
)

/**
 * Renders a scientifically lit and oriented lunar disc matching [LunarSnapshot]'s exact
 * phase angle and observer sky orientation.
 *
 * When [LunarTextureSet] (NASA LRO/LOLA public-domain maps) is supplied, projects the real
 * topography onto a 3D sphere with bilinear sampling, DEM normal shading along the terminator,
 * and Lommel-Seeliger regolith reflectance physics. Falls back to an improved procedural map
 * when running without assets (e.g., JVM unit tests).
 */
object LunarSurfaceRenderer {

    private data class MariaFeature(
        val latDeg: Double,
        val lonDeg: Double,
        val rxDeg: Double,
        val ryDeg: Double,
        val rotRad: Double,
        val strength: Double
    )

    private val maria = listOf(
        MariaFeature(18.5, -57.0, 26.0, 34.0, -0.35, 0.50), // Oceanus Procellarum
        MariaFeature(32.8, -15.6, 23.0, 19.0, 0.12, 0.56),  // Mare Imbrium
        MariaFeature(28.0, 17.5, 13.5, 13.0, 0.10, 0.54),   // Mare Serenitatis
        MariaFeature(8.5, 31.4, 16.5, 14.0, -0.20, 0.58),   // Mare Tranquillitatis
        MariaFeature(17.0, 59.1, 8.2, 6.8, 0.08, 0.62),     // Mare Crisium
        MariaFeature(-7.8, 51.3, 14.0, 13.5, 0.15, 0.52),   // Mare Fecunditatis
        MariaFeature(-15.2, 35.5, 9.0, 8.5, 0.05, 0.50),    // Mare Nectaris
        MariaFeature(-21.3, -16.6, 16.5, 13.0, -0.15, 0.45),// Mare Nubium
        MariaFeature(-24.4, -38.6, 9.2, 8.5, 0.0, 0.52),    // Mare Humorum
        MariaFeature(56.0, 1.4, 34.0, 6.5, 0.05, 0.42),     // Mare Frigoris
        MariaFeature(-5.2, -68.6, 4.2, 5.0, 0.0, 0.62)      // Grimaldi
    )

    /**
     * Renders a square (`sizePx x sizePx`) RGBA lunar disc.
     * Uses real NASA LRO/LOLA maps when [textures] is non-null.
     */
    fun renderLunarDisc(
        snapshot: LunarSnapshot,
        sizePx: Int,
        includeEarthshine: Boolean = true,
        textures: LunarTextureSet? = null
    ): IntArray {
        return if (textures != null) {
            renderWithTextures(snapshot, sizePx, includeEarthshine, textures)
        } else {
            renderProceduralFallback(snapshot, sizePx, includeEarthshine)
        }
    }

    private fun renderWithTextures(
        snapshot: LunarSnapshot,
        sizePx: Int,
        includeEarthshine: Boolean,
        textures: LunarTextureSet
    ): IntArray {
        val s = sizePx.coerceIn(64, 1536)
        val out = IntArray(s * s)
        val cx = (s - 1) * 0.5
        val cy = (s - 1) * 0.5
        val radius = s * 0.47

        // Sun direction in screen-aligned sphere space (0 = UP, +PI/2 = RIGHT, -PI/2 = LEFT).
        val limbAngle = snapshot.brightLimbScreenAngleRad
        val phaseRad = snapshot.phaseAngleDeg.coerceIn(0.0, 180.0) * (PI / 180.0)
        val sinPhase = sin(phaseRad)
        val sunX = sin(limbAngle) * sinPhase
        val sunY = -cos(limbAngle) * sinPhase
        val sunZ = cos(phaseRad)

        // Subtle north-pole roll derived from bright limb angle keeps phase & terminator natural
        // while matching observer sky orientation (waxing vs waning, northern vs southern tilt).
        val poleTiltRad = computeLunarPoleTiltRad(snapshot)
        val cosTilt = cos(-poleTiltRad)
        val sinTilt = sin(-poleTiltRad)

        val earthshineBase = if (includeEarthshine) {
            (0.042 * (1.0 - snapshot.illuminationFraction).coerceIn(0.15, 1.0)).coerceAtLeast(0.012)
        } else {
            0.0
        }

        val invRadius = 1.0 / radius
        val featherPx = max(1.1, s * 0.007)
        val tw = textures.width
        val th = textures.height
        val colorPx = textures.colorPixels
        val dem = textures.demLuma

        // Subtle normal perturbation strength for crisp LOLA crater shadows along the terminator.
        val bumpScale = 1.55

        for (py in 0 until s) {
            val dy = (py - cy) * invRadius
            val row = py * s
            for (px in 0 until s) {
                val dx = (px - cx) * invRadius
                val r2 = dx * dx + dy * dy
                val distPx = sqrt(r2) * radius
                if (distPx > radius + featherPx) continue

                val alphaF = ((radius + featherPx - distPx) / (featherPx * 1.4)).coerceIn(0.0, 1.0)
                val dz = sqrt(max(0.0, 1.0 - r2))

                // Rotate viewer coordinates into north-up lunar near-side coordinates.
                val sx = dx * cosTilt - dy * sinTilt
                val sy = -(dx * sinTilt + dy * cosTilt) // +Y is lunar North
                val latRad = asin(sy.coerceIn(-1.0, 1.0))
                val lonRad = atan2(sx, dz)

                // Map selenographic (lon, lat) -> equirectangular UV centered at lon = 0° (u = 0.5).
                val u = (0.5 + lonRad / (2.0 * PI)).coerceIn(0.0, 0.99999)
                val v = (0.5 - latRad / PI).coerceIn(0.0, 0.99999)

                val uPx = u * (tw - 1)
                val vPx = v * (th - 1)

                val (aR, aG, aB) = sampleColorBilinear(colorPx, tw, th, uPx, vPx)
                val hL = sampleDemBilinear(dem, tw, th, (uPx - 1.0).coerceIn(0.0, (tw - 1).toDouble()), vPx)
                val hR = sampleDemBilinear(dem, tw, th, (uPx + 1.0).coerceIn(0.0, (tw - 1).toDouble()), vPx)
                val hU = sampleDemBilinear(dem, tw, th, uPx, (vPx - 1.0).coerceIn(0.0, (th - 1).toDouble()))
                val hD = sampleDemBilinear(dem, tw, th, uPx, (vPx + 1.0).coerceIn(0.0, (th - 1).toDouble()))

                // Elevation gradient in lunar map frame -> rotate back into viewer frame.
                val gLon = (hL - hR) * bumpScale
                val gLat = (hD - hU) * bumpScale // v increases southward
                // Inverse roll (rotate by +poleTiltRad) into screen axes (screen y points down).
                val bx = gLon * cosTilt + gLat * sinTilt
                val by = -gLon * sinTilt + gLat * cosTilt

                // Mildly weight DEM bump stronger near terminator where grazing sunlight reveals crater rims.
                val mu0Base = (dx * sunX + dy * sunY + dz * sunZ)
                val grazingBoost = (1.0 - abs(mu0Base).coerceIn(0.0, 1.0)) * 0.65 + 0.35
                val pnx = dx + bx * grazingBoost
                val pny = dy + by * grazingBoost
                val pnz = dz
                val invLen = 1.0 / sqrt(pnx * pnx + pny * pny + pnz * pnz).coerceAtLeast(1e-6)
                val ux = pnx * invLen
                val uy = pny * invLen
                val uz = pnz * invLen

                val mu0 = ux * sunX + uy * sunY + uz * sunZ
                val mu = uz.coerceAtLeast(0.002)

                // Lommel-Seeliger + Lambertian hybrid models dusty lunar regolith optics accurately.
                val direct = if (mu0 > 0.0) {
                    val ls = (mu0 / (mu0 + mu)) * 1.62
                    val lambert = mu0 * 0.92
                    // Weight Lommel-Seeliger strongly for realistic uniform full-moon disc brightness.
                    val base = (ls * 0.76 + lambert * 0.24).coerceIn(0.0, 1.38)
                    val terminatorSoft = smoothstep(0.0, 0.055, mu0Base) * smoothstep(-0.02, 0.03, mu0)
                    base * terminatorSoft
                } else {
                    0.0
                }

                val limbAntiAlias = smoothstep(0.0, 0.09, dz)
                val shade = (direct * (0.90 + 0.10 * limbAntiAlias) + earthshineBase * (0.6 + 0.4 * dz))
                    .coerceIn(0.0, 1.32)

                // Mild photographic contrast lift makes maria & Tycho rays pop like a real telephoto shot.
                val cR = applyLunarTone(aR / 255.0) * shade
                val cG = applyLunarTone(aG / 255.0) * shade
                val cB = applyLunarTone(aB / 255.0) * shade

                // Very subtle warm optical balance typical of real earthbound atmospheric moon shots.
                val r = (cR * 1.01 * 255.0).roundToInt().coerceIn(0, 255)
                val g = (cG * 1.00 * 255.0).roundToInt().coerceIn(0, 255)
                val b = (cB * 0.98 * 255.0).roundToInt().coerceIn(0, 255)
                val a = (alphaF * 255.0).roundToInt().coerceIn(0, 255)

                out[row + px] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    /**
     * Gentle photographic S-curve lift so dark maria and bright ejecta rays keep natural dynamic range.
     */
    private fun applyLunarTone(v: Double): Double {
        val c = v.coerceIn(0.0, 1.0)
        val contrasted = (c - 0.5) * 1.24 + 0.52
        return contrasted.coerceIn(0.06, 1.0)
    }

    /**
     * Exact screen-space clockwise roll of the lunar north pole relative to observer zenith
     * (from the astronomical parallactic angle `q`: smooth and exact across all phases,
     * including Full Moon and Southern Hemisphere inversion).
     */
    private fun computeLunarPoleTiltRad(snapshot: LunarSnapshot): Double {
        return snapshot.parallacticScreenAngleRad
    }

    private fun sampleColorBilinear(
        pixels: IntArray,
        w: Int,
        h: Int,
        x: Double,
        y: Double
    ): Triple<Double, Double, Double> {
        val x0 = floor(x).toInt().coerceIn(0, w - 1)
        val y0 = floor(y).toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = x - x0
        val fy = y - y0

        val p00 = pixels[y0 * w + x0]
        val p10 = pixels[y0 * w + x1]
        val p01 = pixels[y1 * w + x0]
        val p11 = pixels[y1 * w + x1]

        fun lerpCh(shift: Int): Double {
            val c00 = (p00 ushr shift) and 0xFF
            val c10 = (p10 ushr shift) and 0xFF
            val c01 = (p01 ushr shift) and 0xFF
            val c11 = (p11 ushr shift) and 0xFF
            val top = c00 + (c10 - c00) * fx
            val bot = c01 + (c11 - c01) * fx
            return top + (bot - top) * fy
        }

        return Triple(lerpCh(16), lerpCh(8), lerpCh(0))
    }

    private fun sampleDemBilinear(
        dem: FloatArray,
        w: Int,
        h: Int,
        x: Double,
        y: Double
    ): Double {
        val x0 = floor(x).toInt().coerceIn(0, w - 1)
        val y0 = floor(y).toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = x - x0
        val fy = y - y0

        val d00 = dem[y0 * w + x0].toDouble()
        val d10 = dem[y0 * w + x1].toDouble()
        val d01 = dem[y1 * w + x0].toDouble()
        val d11 = dem[y1 * w + x1].toDouble()
        val top = d00 + (d10 - d00) * fx
        val bot = d01 + (d11 - d01) * fx
        return top + (bot - top) * fy
    }

    /**
     * Clean, streak-free procedural fallback used only when asset maps are unavailable (e.g., unit tests).
     */
    private fun renderProceduralFallback(
        snapshot: LunarSnapshot,
        sizePx: Int,
        includeEarthshine: Boolean
    ): IntArray {
        val s = sizePx.coerceIn(64, 1536)
        val out = IntArray(s * s)
        val cx = (s - 1) * 0.5
        val cy = (s - 1) * 0.5
        val radius = s * 0.47

        val limbAngle = snapshot.brightLimbScreenAngleRad
        val phaseRad = snapshot.phaseAngleDeg.coerceIn(0.0, 180.0) * (PI / 180.0)
        val sinPhase = sin(phaseRad)
        val sunX = sin(limbAngle) * sinPhase
        val sunY = -cos(limbAngle) * sinPhase
        val sunZ = cos(phaseRad)

        val earthshineBase = if (includeEarthshine) {
            (0.04 * (1.0 - snapshot.illuminationFraction).coerceIn(0.15, 1.0)).coerceAtLeast(0.012)
        } else {
            0.0
        }

        val invRadius = 1.0 / radius
        val featherPx = max(1.2, s * 0.008)

        for (py in 0 until s) {
            val dy = (py - cy) * invRadius
            val row = py * s
            for (px in 0 until s) {
                val dx = (px - cx) * invRadius
                val r2 = dx * dx + dy * dy
                val distPx = sqrt(r2) * radius
                if (distPx > radius + featherPx) continue

                val alphaF = ((radius + featherPx - distPx) / (featherPx * 1.4)).coerceIn(0.0, 1.0)
                val dz = sqrt(max(0.0, 1.0 - r2))
                val latDeg = asin((-dy).coerceIn(-1.0, 1.0)) * (180.0 / PI)
                val lonDeg = atan2(dx, dz) * (180.0 / PI)

                val n1 = fbm(lonDeg * 0.07 + 11.3, latDeg * 0.07 - 4.7, 4)
                val n2 = fbm(lonDeg * 0.22 - 3.1, latDeg * 0.22 + 8.9, 3)
                var albedo = 0.78 + (n1 - 0.5) * 0.14 + (n2 - 0.5) * 0.08
                var mariaMask = 0.0
                for (m in maria) {
                    val mx = (lonDeg + (n1 - 0.5) * 9.0 - m.lonDeg) * cos(m.latDeg * (PI / 180.0))
                    val my = latDeg + (n2 - 0.5) * 7.0 - m.latDeg
                    val c = cos(m.rotRad)
                    val sn = sin(m.rotRad)
                    val lx = (mx * c - my * sn) / m.rxDeg
                    val ly = (mx * sn + my * c) / m.ryDeg
                    val d = sqrt(lx * lx + ly * ly)
                    val contrib = (1.0 - smoothstep(0.3, 1.15, d)) * m.strength
                    if (contrib > mariaMask) mariaMask = contrib
                }
                albedo = (albedo - mariaMask * 0.48).coerceIn(0.22, 0.96)

                val mu0 = dx * sunX + dy * sunY + dz * sunZ
                val mu = dz.coerceAtLeast(0.002)
                val direct = if (mu0 > 0.0) {
                    val ls = (mu0 / (mu0 + mu)) * 1.5
                    (ls * 0.75 + mu0 * 0.25) * smoothstep(0.0, 0.06, mu0)
                } else 0.0

                val shade = (direct + earthshineBase).coerceIn(0.0, 1.25)
                val v = (albedo * shade * 255.0).roundToInt().coerceIn(0, 255)
                val a = (alphaF * 255.0).roundToInt().coerceIn(0, 255)
                out[row + px] = (a shl 24) or (v shl 16) or (v shl 8) or (v * 0.97).roundToInt()
            }
        }
        return out
    }

    private fun fbm(x: Double, y: Double, octaves: Int): Double {
        var sum = 0.0
        var amp = 0.5
        var freq = 1.0
        var norm = 0.0
        for (i in 0 until octaves) {
            sum += valueNoise(x * freq, y * freq) * amp
            norm += amp
            amp *= 0.5
            freq *= 2.05
        }
        return if (norm > 0.0) sum / norm else 0.5
    }

    private fun valueNoise(x: Double, y: Double): Double {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val xf = x - xi
        val yf = y - yi
        val u = xf * xf * (3.0 - 2.0 * xf)
        val v = yf * yf * (3.0 - 2.0 * yf)
        val n00 = hash2d(xi, yi)
        val n10 = hash2d(xi + 1, yi)
        val n01 = hash2d(xi, yi + 1)
        val n11 = hash2d(xi + 1, yi + 1)
        return (n00 + (n10 - n00) * u) + ((n01 + (n11 - n01) * u) - (n00 + (n10 - n00) * u)) * v
    }

    private fun hash2d(x: Int, y: Int): Double {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0x7FFFFFFF) / 2147483647.0
    }

    private fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }
}
