package com.telezoom.camera.moon

import com.telezoom.camera.zoom.ImageEnhancer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Photographic multi-stage Moon enhancement pipeline engineered to produce crisp,
 * natural telescope-grade lunar images with ZERO "pasted sticker" edges:
 *
 * 1. Centroid-aligned 5-frame burst stacking (cancels handheld tremor at 30x–100x).
 * 2. Continuous twilight-safe sky attenuation & highlight roll-off (`REAL`) — no halo rings!
 * 3. Samsung-style **Auto-Aligned Photographic Detail Enhancer** (`ASTRO`):
 *    - Fits the true geometric lunar circle `(cx, cy, r)` and phone roll angle against
 *      the real captured lit silhouette (accurate even on quarter/gibbous/crescent phases!).
 *    - Uses bilinear-sampled NASA LRO/LOLA luminance shaded to match the real moon's exact
 *      phase, white-balance tint, dynamic range, and optical softness.
 *    - Preserves real sky glow, atmospheric halo, foreground clouds/branches, and subtle
 *      sensor micro-grain so the Moon looks optically captured by the phone lens.
 */
object MoonEnhancer {

    /**
     * Aligns each frame by its bright lunar centroid to frame 0 and stacks them via mean averaging.
     */
    fun alignAndStackMoonFrames(
        frames: List<IntArray>,
        width: Int,
        height: Int
    ): IntArray {
        require(frames.isNotEmpty()) { "At least one frame required" }
        if (frames.size == 1) return frames.first().copyOf()
        val pixelCount = width * height
        val valid = frames.filter { it.size == pixelCount }
        if (valid.size <= 1) return valid.firstOrNull()?.copyOf() ?: frames.first().copyOf()

        val ref = findBrightCentroid(valid.first(), width, height)
        val aligned = mutableListOf(valid.first())

        for (i in 1 until valid.size) {
            val f = valid[i]
            val c = findBrightCentroid(f, width, height)
            val dx = (ref.first - c.first).roundToInt().coerceIn(-width / 4, width / 4)
            val dy = (ref.second - c.second).roundToInt().coerceIn(-height / 4, height / 4)
            aligned += if (dx == 0 && dy == 0) f else shiftFrame(f, width, height, dx, dy)
        }

        return ImageEnhancer.blendBurstFrames(aligned, width, height)
    }

    /**
     * Pure real-pixel enhancement (`REAL` mode):
     * continuous smooth sky noise suppression (zero halo discontinuity rings!),
     * gentle highlight roll-off recovering crater contrast, and lunar-masked sharpening.
     */
    fun enhanceRealMoonPixels(
        src: IntArray,
        width: Int,
        height: Int,
        detection: MoonDetection,
        sharpenStrength: Float = 0.85f
    ): IntArray {
        if (src.size != width * height || width < 8 || height < 8) return src.copyOf()

        // Estimate true background sky luminance cleanly from image borders (immune to partial-moon center bias).
        var skySum = 0.0
        var skyCount = 0
        val border = max(2, min(width, height) / 14)
        for (y in 0 until height step 2) {
            val row = y * width
            for (x in 0 until width step 2) {
                if (x < border || x >= width - border || y < border || y >= height - border) {
                    val p = src[row + x]
                    skySum += 0.299 * ((p ushr 16) and 0xFF) + 0.587 * ((p ushr 8) and 0xFF) + 0.114 * (p and 0xFF)
                    skyCount++
                }
            }
        }
        val skyMean = if (skyCount > 0) (skySum / skyCount).toFloat() else detection.skyMeanLuma
        val skyLow = skyMean.coerceIn(4f, 68f)
        val skyHigh = (skyLow + 32f).coerceAtMost(120f)

        // Pass 1: Strictly C1-continuous luminance tone curve (never creates cutout rings around Moon glow!).
        val balanced = IntArray(src.size)
        for (i in src.indices) {
            val p = src[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val luma = 0.299f * r + 0.587f * g + 0.114f * b

            // Smooth blend from gently denoised dark sky (0.76x) into recovered lunar highlights (1.0x).
            val isMoonRegion = smoothstep(skyLow, skyHigh, luma)
            val norm = (luma / 255f).coerceIn(0f, 1f)

            val moonCurve = if (detection.isOverexposed) {
                // Gentle filmic shoulder pulls blown white moons back into textured silver/gold.
                (norm.toDouble().pow(1.18).toFloat() * 0.93f) * 255f
            } else {
                // Subtle mid-tone clarity S-curve.
                ((norm * 0.86f + smoothstep(0.06f, 0.94f, norm) * 0.14f) * 255f)
            }
            val skyCurve = (luma * 0.78f).coerceAtLeast(0f)
            val targetLuma = (skyCurve * (1f - isMoonRegion) + moonCurve * isMoonRegion).coerceIn(0f, 255f)

            val scale = if (luma > 1f) (targetLuma / luma).coerceIn(0.45f, 1.55f) else 1f
            val oR = (r * scale).roundToInt().coerceIn(0, 255)
            val oG = (g * scale).roundToInt().coerceIn(0, 255)
            val oB = (b * scale).roundToInt().coerceIn(0, 255)
            balanced[i] = (0xFF shl 24) or (oR shl 16) or (oG shl 8) or oB
        }

        // Pass 2: Masked edge-aware unsharp clarity applied smoothly by pixel luminance (never spatial circle ring!).
        val sharpAmount = sharpenStrength.coerceIn(0f, 1.15f)
        if (sharpAmount <= 0.02f) return balanced

        val sharpened = ImageEnhancer.applyUnsharpMask(balanced, width, height, sharpAmount, threshold = 4)
        for (i in balanced.indices) {
            val p = balanced[i]
            val luma = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
            val mask = smoothstep(skyLow + 18f, skyLow + 65f, luma)
            if (mask <= 0.01f) {
                sharpened[i] = p
            } else if (mask < 0.99f) {
                val sp = sharpened[i]
                val oR = (((p ushr 16) and 0xFF) * (1f - mask) + ((sp ushr 16) and 0xFF) * mask).roundToInt()
                val oG = (((p ushr 8) and 0xFF) * (1f - mask) + ((sp ushr 8) and 0xFF) * mask).roundToInt()
                val oB = ((p and 0xFF) * (1f - mask) + (sp and 0xFF) * mask).roundToInt()
                sharpened[i] = (0xFF shl 24) or (oR shl 16) or (oG shl 8) or oB
            }
        }
        return sharpened
    }

    /**
     * Convenience wrapper retained for API compatibility & unit tests.
     */
    fun fuseWithAstroDetail(
        realEnhanced: IntArray,
        width: Int,
        height: Int,
        detection: MoonDetection,
        lunarDisc: IntArray,
        discSizePx: Int,
        blendWeight: Float = 0.72f
    ): IntArray {
        val cxPx = detection.centerX * width
        val cyPx = detection.centerY * height
        val rPx = (detection.radiusNorm * min(width, height)).coerceAtLeast(8f)
        return applyPhotographicDetailTransfer(
            realEnhanced = realEnhanced,
            width = width,
            height = height,
            centerX = cxPx,
            centerY = cyPx,
            radiusPx = rPx,
            skyMeanLuma = detection.skyMeanLuma,
            refDisc = lunarDisc,
            discSizePx = discSizePx,
            detailStrength = blendWeight
        )
    }

    /**
     * Full Samsung-style **Auto-Aligned Photographic Detail Enhancer**:
     * 1. Fits the true geometric lunar circle `(cx, cy, r)` and phone roll offset against the
     *    actual illuminated silhouette (prevents partial/gibbous moons from shifting off-center!).
     * 2. Renders the NASA LRO/LOLA disc at matched resolution with crisp optical softening.
     * 3. Transfers bilinear-sampled realistic lunar detail strictly inside the sunlit real
     *    moon interior, preserving the real sky glow, atmospheric halo, foreground clouds,
     *    and exact RGB color temperature.
     */
    fun autoAlignAndEnhanceMoon(
        realEnhanced: IntArray,
        width: Int,
        height: Int,
        detection: MoonDetection,
        snapshot: LunarSnapshot,
        textures: LunarTextureSet?,
        detailStrength: Float = 0.80f
    ): IntArray {
        if (realEnhanced.size != width * height || width < 32 || height < 32) {
            return realEnhanced.copyOf()
        }

        val fit = fitGeometricMoonCircleAndRoll(
            realPixels = realEnhanced,
            width = width,
            height = height,
            initial = detection,
            baseSnapshot = snapshot,
            textures = textures
        )

        val discSize = (fit.radiusPx / 0.47f).roundToInt().coerceIn(256, 960)
        val alignedSnapshot = snapshot.copy(
            brightLimbScreenAngleRad = snapshot.brightLimbScreenAngleRad + fit.rollOffsetRad,
            parallacticScreenAngleRad = snapshot.parallacticScreenAngleRad + fit.rollOffsetRad
        )
        val refDisc = LunarSurfaceRenderer.renderLunarDisc(
            snapshot = alignedSnapshot,
            sizePx = discSize,
            includeEarthshine = false,
            textures = textures
        )

        return applyPhotographicDetailTransfer(
            realEnhanced = realEnhanced,
            width = width,
            height = height,
            centerX = fit.centerX,
            centerY = fit.centerY,
            radiusPx = fit.radiusPx,
            skyMeanLuma = fit.skyMeanLuma,
            refDisc = refDisc,
            discSizePx = discSize,
            detailStrength = detailStrength
        )
    }

    private data class GeometricFit(
        val centerX: Float,
        val centerY: Float,
        val radiusPx: Float,
        val rollOffsetRad: Double,
        val skyMeanLuma: Float
    )

    /**
     * Fits the true lunar **sphere** center `(cx, cy)`, radius `R`, and handheld roll angle
     * by matching candidate NASA illuminated silhouettes directly to the real bright lunar mask.
     * Solves both tilted phone grips AND partial/gibbous/crescent Moon centroid shift!
     */
    private fun fitGeometricMoonCircleAndRoll(
        realPixels: IntArray,
        width: Int,
        height: Int,
        initial: MoonDetection,
        baseSnapshot: LunarSnapshot,
        textures: LunarTextureSet?
    ): GeometricFit {
        // Work on a compact 80xH normalized grayscale map for fast, rock-solid alignment (<15ms).
        val sw = 80
        val sh = max(48, ((height.toFloat() / width) * sw).roundToInt())
        val scaleX = sw.toFloat() / width
        val scaleY = sh.toFloat() / height
        val sMin = min(sw, sh).toFloat()

        val lumaSmall = FloatArray(sw * sh)
        var maxL = 0f
        var borderSum = 0.0
        var borderCnt = 0
        for (sy in 0 until sh) {
            val ry = (sy / scaleY).toInt().coerceIn(0, height - 1)
            for (sx in 0 until sw) {
                val rx = (sx / scaleX).toInt().coerceIn(0, width - 1)
                val p = realPixels[ry * width + rx]
                val l = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
                lumaSmall[sy * sw + sx] = l
                if (l > maxL) maxL = l
                if (sx < 5 || sx >= sw - 5 || sy < 5 || sy >= sh - 5) {
                    borderSum += l
                    borderCnt++
                }
            }
        }
        val skyL = if (borderCnt > 0) (borderSum / borderCnt).toFloat() else initial.skyMeanLuma
        // Low outer-limb threshold so dark basalt maria and thin clouds do NOT carve holes out of the circle.
        val outerThresh = skyL + (maxL - skyL) * 0.22f

        var minX = sw; var maxX = 0; var minY = sh; var maxY = 0
        var litCount = 0
        val rowFirst = IntArray(sh) { -1 }
        val rowLast = IntArray(sh) { -1 }
        for (sy in 0 until sh) {
            for (sx in 0 until sw) {
                if (lumaSmall[sy * sw + sx] >= outerThresh) {
                    litCount++
                    if (sx < minX) minX = sx
                    if (sx > maxX) maxX = sx
                    if (sy < minY) minY = sy
                    if (sy > maxY) maxY = sy
                    if (rowFirst[sy] == -1) rowFirst[sy] = sx
                    rowLast[sy] = sx
                }
            }
        }

        if (litCount < 16) {
            return GeometricFit(
                centerX = initial.centerX * width,
                centerY = initial.centerY * height,
                radiusPx = initial.radiusNorm * min(width, height),
                rollOffsetRad = 0.0,
                skyMeanLuma = skyL
            )
        }

        val boxW = (maxX - minX + 1).toFloat()
        val boxH = (maxY - minY + 1).toFloat()
        val boxCx = (minX + maxX) * 0.5f
        val boxCy = (minY + maxY) * 0.5f
        val isNearlyFull = baseSnapshot.illuminationFraction > 0.88
        val boxR = max(boxW, boxH) * 0.5f * if (isNearlyFull) 0.94f else 0.98f

        // Row-filled outer mask keeps dark maria / cloud bands solid inside the lunar silhouette.
        val realMask = FloatArray(sw * sh)
        for (sy in 0 until sh) {
            val f = rowFirst[sy]
            val l = rowLast[sy]
            if (f != -1 && l >= f) {
                for (sx in f..l) {
                    realMask[sy * sw + sx] = 1f
                }
            }
        }

        val sampleSize = 48
        var bestRoll = 0.0
        var bestRollScore = Double.NEGATIVE_INFINITY
        var bestCxS = boxCx
        var bestCyS = boxCy
        var bestRS = boxR

        val angleSteps = if (isNearlyFull) {
            (-9..9).map { it * 20.0 }
        } else {
            (-18..17).map { it * 10.0 }
        }

        for (deg in angleSteps) {
            val rollRad = deg * (PI / 180.0)
            val cand = baseSnapshot.copy(
                brightLimbScreenAngleRad = baseSnapshot.brightLimbScreenAngleRad + rollRad,
                parallacticScreenAngleRad = baseSnapshot.parallacticScreenAngleRad + rollRad
            )
            val ref = LunarSurfaceRenderer.renderLunarDisc(cand, sampleSize, includeEarthshine = false, textures = textures)

            if (isNearlyFull) {
                val corr = correlateNormalized(lumaSmall, sw, sh, boxCx, boxCy, boxR, ref, sampleSize)
                val score = corr + 0.05 * cos(rollRad)
                if (score > bestRollScore) {
                    bestRollScore = score
                    bestRoll = rollRad
                    bestCxS = boxCx
                    bestCyS = boxCy
                    bestRS = boxR
                }
            } else {
                var rMinX = sampleSize; var rMaxX = 0; var rMinY = sampleSize; var rMaxY = 0
                var refLitN = 0
                val refMask = FloatArray(ref.size)
                for (py in 0 until sampleSize) {
                    for (px in 0 until sampleSize) {
                        val p = ref[py * sampleSize + px]
                        val a = ((p ushr 24) and 0xFF) / 255f
                        val l = (0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)) * a
                        val m = smoothstep(20f, 70f, l)
                        refMask[py * sampleSize + px] = m
                        if (m > 0.35f) {
                            refLitN++
                            if (px < rMinX) rMinX = px; if (px > rMaxX) rMaxX = px
                            if (py < rMinY) rMinY = py; if (py > rMaxY) rMaxY = py
                        }
                    }
                }
                if (refLitN < 12) continue

                val refSpan = max(rMaxX - rMinX + 1, rMaxY - rMinY + 1).toFloat()
                val refBoxCx = (rMinX + rMaxX) * 0.5f
                val refBoxCy = (rMinY + rMaxY) * 0.5f
                val discScale = (boxR * 2f) / refSpan.coerceAtLeast(8f)
                val estR = (sampleSize * 0.47f) * discScale
                val estCx = boxCx + (sampleSize * 0.5f - refBoxCx) * discScale
                val estCy = boxCy + (sampleSize * 0.5f - refBoxCy) * discScale

                val overlap = scoreSilhouette(realMask, sw, sh, estCx, estCy, estR, refMask, sampleSize)
                val mariaCorr = correlateNormalized(lumaSmall, sw, sh, estCx, estCy, estR, ref, sampleSize) * 0.30
                val score = overlap + mariaCorr + 0.02 * cos(rollRad)
                if (score > bestRollScore) {
                    bestRollScore = score
                    bestRoll = rollRad
                    bestCxS = estCx
                    bestCyS = estCy
                    bestRS = estR
                }
            }
        }

        // Phase 2: Gentle local (cx, cy, r) refinement allowing expansion to true unclipped lunar radius.
        var refinedCx = bestCxS
        var refinedCy = bestCyS
        var refinedR = bestRS
        if (!isNearlyFull) {
            val refBest = LunarSurfaceRenderer.renderLunarDisc(
                baseSnapshot.copy(
                    brightLimbScreenAngleRad = baseSnapshot.brightLimbScreenAngleRad + bestRoll,
                    parallacticScreenAngleRad = baseSnapshot.parallacticScreenAngleRad + bestRoll
                ),
                sampleSize,
                includeEarthshine = false,
                textures = textures
            )
            val refMaskBest = FloatArray(refBest.size) { i ->
                val p = refBest[i]
                val a = ((p ushr 24) and 0xFF) / 255f
                val l = (0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)) * a
                smoothstep(20f, 70f, l)
            }
            var bestRefine = Double.NEGATIVE_INFINITY
            val rFactors = floatArrayOf(0.96f, 1.00f, 1.05f, 1.11f, 1.17f)
            for (rf in rFactors) {
                val cr = (bestRS * rf).coerceIn(6f, sMin * 0.48f)
                for (dy in -2..2) {
                    val cy = bestCyS + dy * 1.2f
                    for (dx in -2..2) {
                        val cx = bestCxS + dx * 1.2f
                        val s = scoreSilhouette(realMask, sw, sh, cx, cy, cr, refMaskBest, sampleSize)
                        if (s > bestRefine) {
                            bestRefine = s
                            refinedCx = cx
                            refinedCy = cy
                            refinedR = cr
                        }
                    }
                }
            }
        }

        return GeometricFit(
            centerX = (refinedCx / scaleX).coerceIn(width * 0.08f, width * 0.92f),
            centerY = (refinedCy / scaleY).coerceIn(height * 0.08f, height * 0.92f),
            radiusPx = (refinedR / scaleX).coerceIn(10f, min(width, height) * 0.48f),
            rollOffsetRad = bestRoll,
            skyMeanLuma = skyL
        )
    }

    private fun scoreSilhouette(
        realMask: FloatArray,
        sw: Int,
        sh: Int,
        cx: Float,
        cy: Float,
        r: Float,
        refMask: FloatArray,
        sampleSize: Int
    ): Double {
        val half = r / 0.47f
        val left = cx - half
        val top = cy - half
        val invScale = sampleSize / (half * 2f)
        var inter = 0.0
        var union = 0.0
        for (py in 0 until sh step 2) {
            val sy = ((py - top) * invScale).toInt()
            for (px in 0 until sw step 2) {
                val sx = ((px - left) * invScale).toInt()
                val rm = realMask[py * sw + px]
                val tm = if (sx in 0 until sampleSize && sy in 0 until sampleSize) {
                    refMask[sy * sampleSize + sx]
                } else 0f
                inter += min(rm, tm)
                union += max(rm, tm)
            }
        }
        return if (union > 1e-3) inter / union else 0.0
    }

    private fun correlateNormalized(
        lumaSmall: FloatArray,
        sw: Int,
        sh: Int,
        cx: Float,
        cy: Float,
        r: Float,
        ref: IntArray,
        sampleSize: Int
    ): Double {
        val half = r / 0.47f
        val left = cx - half
        val top = cy - half
        val scaleToReal = (half * 2f) / sampleSize
        var sumA = 0.0; var sumB = 0.0; var cnt = 0
        val valsA = FloatArray(sampleSize * sampleSize)
        val valsB = FloatArray(sampleSize * sampleSize)
        val valid = BooleanArray(sampleSize * sampleSize)
        for (py in 0 until sampleSize step 2) {
            val ry = (top + py * scaleToReal).toInt()
            if (ry !in 0 until sh) continue
            for (px in 0 until sampleSize step 2) {
                val rx = (left + px * scaleToReal).toInt()
                if (rx !in 0 until sw) continue
                val p = ref[py * sampleSize + px]
                if (((p ushr 24) and 0xFF) < 128) continue
                val idx = py * sampleSize + px
                val a = lumaSmall[ry * sw + rx]
                val b = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
                valsA[idx] = a; valsB[idx] = b; valid[idx] = true
                sumA += a; sumB += b; cnt++
            }
        }
        if (cnt < 20) return 0.0
        val meanA = sumA / cnt
        val meanB = sumB / cnt
        var num = 0.0; var da = 0.0; var db = 0.0
        for (i in valid.indices) {
            if (!valid[i]) continue
            val va = valsA[i] - meanA
            val vb = valsB[i] - meanB
            num += va * vb; da += va * va; db += vb * vb
        }
        return if (da > 1e-3 && db > 1e-3) num / sqrt(da * db) else 0.0
    }

    /**
     * Bilinear-sampled, PSF-matched, color-temperature-matched frequency-separation
     * detail transfer with deep limb feathering and cloud/occlusion preservation.
     */
    private fun applyPhotographicDetailTransfer(
        realEnhanced: IntArray,
        width: Int,
        height: Int,
        centerX: Float,
        centerY: Float,
        radiusPx: Float,
        skyMeanLuma: Float,
        refDisc: IntArray,
        discSizePx: Int,
        detailStrength: Float
    ): IntArray {
        val strength = detailStrength.coerceIn(0.30f, 0.90f)
        val targetHalfSize = radiusPx / 0.47f
        val left = centerX - targetHalfSize
        val top = centerY - targetHalfSize
        val scaleToDisc = (discSizePx - 1).toFloat() / (targetHalfSize * 2f)

        val refLumaRaw = FloatArray(discSizePx * discSizePx)
        val refAlpha = FloatArray(discSizePx * discSizePx)
        for (i in refLumaRaw.indices) {
            val p = refDisc[i]
            refAlpha[i] = ((p ushr 24) and 0xFF) / 255f
            refLumaRaw[i] = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
        }

        // Gentle optical PSF softening so NASA detail matches a real smartphone telephoto lens naturally.
        val psfRadius = max(1, (discSizePx * 0.0022f).roundToInt()).coerceAtMost(2)
        val refLumaSoft = separableBoxBlur(refLumaRaw, discSizePx, discSizePx, psfRadius)
        val refLumaLow = separableBoxBlur(refLumaSoft, discSizePx, discSizePx, max(5, (discSizePx * 0.055f).roundToInt()).coerceAtMost(26))

        var refLitSum = 0.0; var refLitCnt = 0
        for (i in refLumaSoft.indices) {
            if (refAlpha[i] > 0.7f && refLumaSoft[i] > 38f) {
                refLitSum += refLumaSoft[i]
                refLitCnt++
            }
        }
        val refMeanLit = if (refLitCnt > 10) (refLitSum / refLitCnt).toFloat() else 140f

        val x0 = max(0, left.toInt())
        val x1 = min(width - 1, (left + targetHalfSize * 2f).roundToInt())
        val y0 = max(0, top.toInt())
        val y1 = min(height - 1, (top + targetHalfSize * 2f).roundToInt())

        // Measure the real camera moon's exact sunlit RGB color temperature & luminance.
        var realRSum = 0.0; var realGSum = 0.0; var realBSum = 0.0
        var realLSum = 0.0; var realCnt = 0
        for (y in y0..y1) {
            val row = y * width
            for (x in x0..x1) {
                if (hypot((x - centerX).toDouble(), (y - centerY).toDouble()) > radiusPx * 0.90) continue
                val p = realEnhanced[row + x]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                val l = 0.299f * r + 0.587f * g + 0.114f * b
                if (l > max(75f, skyMeanLuma + 52f)) {
                    realRSum += r; realGSum += g; realBSum += b; realLSum += l; realCnt++
                }
            }
        }
        val realMeanL = if (realCnt > 12) (realLSum / realCnt).toFloat() else 170f
        val realMeanR = if (realCnt > 12) (realRSum / realCnt).toFloat() else realMeanL
        val realMeanG = if (realCnt > 12) (realGSum / realCnt).toFloat() else realMeanL
        val realMeanB = if (realCnt > 12) (realBSum / realCnt).toFloat() else realMeanL

        // Preserve warm golden harvest moons, silver zenith moons, and twilight cool casts authentically.
        val lumNorm = max(1f, 0.299f * realMeanR + 0.587f * realMeanG + 0.114f * realMeanB)
        val tintR = (realMeanR / lumNorm).coerceIn(0.84f, 1.20f)
        val tintG = (realMeanG / lumNorm).coerceIn(0.88f, 1.12f)
        val tintB = (realMeanB / lumNorm).coerceIn(0.74f, 1.16f)

        val targetExposureL = min(210f, max(164f, realMeanL * 1.04f))
        val out = realEnhanced.copyOf()

        for (y in y0..y1) {
            val rowOut = y * width
            val syF = (y - top) * scaleToDisc
            if (syF < 0f || syF > discSizePx - 1f) continue
            for (x in x0..x1) {
                val dist = hypot((x - centerX).toDouble(), (y - centerY).toDouble()).toFloat()
                // Smooth outer edge feather melts seamlessly into the real camera's optical limb glow!
                val limbMask = 1f - smoothstep(radiusPx * 0.86f, radiusPx * 1.005f, dist)
                if (limbMask <= 0.004f) continue

                val sxF = (x - left) * scaleToDisc
                if (sxF < 0f || sxF > discSizePx - 1f) continue

                val aRef = sampleFloatBilinear(refAlpha, discSizePx, discSizePx, sxF, syF)
                if (aRef <= 0.01f) continue

                val realP = realEnhanced[rowOut + x]
                val rR = ((realP ushr 16) and 0xFF).toFloat()
                val rG = ((realP ushr 8) and 0xFF).toFloat()
                val rB = (realP and 0xFF).toFloat()
                val realL = 0.299f * rR + 0.587f * rG + 0.114f * rB

                // Real sunlit presence mask keeps dark twilight sky, trees, and dark clouds completely intact!
                val cloudFloor = max(skyMeanLuma + 16f, realMeanL * 0.17f)
                val realLitMask = smoothstep(cloudFloor * 0.72f, cloudFloor * 1.45f, realL)
                if (realLitMask <= 0.005f) continue

                // Bilinear sampling eliminates ALL blocky pixel staircases!
                val refL = sampleFloatBilinear(refLumaSoft, discSizePx, discSizePx, sxF, syF)
                val refLow = sampleFloatBilinear(refLumaLow, discSizePx, discSizePx, sxF, syF).coerceAtLeast(20f)

                // Realistic photographic frequency balance: silky highlands + natural dark maria + crisp crater rims.
                val refNormL = (refL / refMeanLit).coerceIn(0.08f, 1.38f)
                val fineRatio = (refL / refLow).coerceIn(0.74f, 1.30f)
                val refShadedL = (targetExposureL * refNormL.toDouble().pow(0.95).toFloat() * fineRatio.toDouble().pow(0.68).toFloat())
                    .coerceIn(skyMeanLuma * 0.45f, 228f)

                // Local luminance fusion respects real cloud dimming where realL dips below sunlit moon!
                val localBrightnessRatio = (realL / realMeanL.coerceAtLeast(1f)).coerceIn(0.18f, 1.18f)
                val cloudFactor = smoothstep(0.20f, 0.74f, localBrightnessRatio)
                val grain = deterministicGrain(x, y) * 1.4f
                val targetL = (refShadedL * (0.48f + 0.52f * cloudFactor) + grain).coerceIn(0f, 240f)

                val refLitWeight = smoothstep(8f, 62f, refL)
                val w = (limbMask * realLitMask * aRef * strength * (0.40f + 0.60f * cloudFactor) * (0.50f + 0.50f * refLitWeight))
                    .coerceIn(0f, 0.90f)

                // Color matched softly to the real moon's exact RGB temperature.
                val targetR = targetL * tintR
                val targetG = targetL * tintG
                val targetB = targetL * tintB

                val oR = (rR * (1f - w) + targetR * w).roundToInt().coerceIn(0, 255)
                val oG = (rG * (1f - w) + targetG * w).roundToInt().coerceIn(0, 255)
                val oB = (rB * (1f - w) + targetB * w).roundToInt().coerceIn(0, 255)

                out[rowOut + x] = (0xFF shl 24) or (oR shl 16) or (oG shl 8) or oB
            }
        }
        return out
    }

    private fun sampleFloatBilinear(arr: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
        val x0 = floor(x).toInt().coerceIn(0, w - 1)
        val y0 = floor(y).toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = x - x0
        val fy = y - y0
        val top = arr[y0 * w + x0] + (arr[y0 * w + x1] - arr[y0 * w + x0]) * fx
        val bot = arr[y1 * w + x0] + (arr[y1 * w + x1] - arr[y1 * w + x0]) * fx
        return top + (bot - top) * fy
    }

    private fun separableBoxBlur(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        if (radius <= 0) return src.copyOf()
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        val window = radius * 2 + 1

        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (i in -radius..radius) sum += src[row + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = sum / window
                val rem = (x - radius).coerceIn(0, w - 1)
                val add = (x + radius + 1).coerceIn(0, w - 1)
                sum += src[row + add] - src[row + rem]
            }
        }
        for (x in 0 until w) {
            var sum = 0f
            for (i in -radius..radius) sum += tmp[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = sum / window
                val rem = (y - radius).coerceIn(0, h - 1)
                val add = (y + radius + 1).coerceIn(0, h - 1)
                sum += tmp[add * w + x] - tmp[rem * w + x]
            }
        }
        return out
    }

    private fun deterministicGrain(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFF) / 32767.5f - 1f
    }

    internal fun findBrightCentroid(pixels: IntArray, width: Int, height: Int): Pair<Float, Float> {
        var maxL = 0f
        for (p in pixels) {
            val l = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
            if (l > maxL) maxL = l
        }
        val thresh = (maxL * 0.72f).coerceAtLeast(80f)
        var sumW = 0.0; var sumX = 0.0; var sumY = 0.0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val p = pixels[row + x]
                val l = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
                if (l >= thresh) {
                    val weight = (l - thresh + 1f).toDouble()
                    sumW += weight; sumX += x * weight; sumY += y * weight
                }
            }
        }
        return if (sumW > 0.0) (sumX / sumW).toFloat() to (sumY / sumW).toFloat()
        else (width * 0.5f) to (height * 0.5f)
    }

    private fun shiftFrame(src: IntArray, width: Int, height: Int, dx: Int, dy: Int): IntArray {
        val out = IntArray(src.size) { 0xFF000000.toInt() }
        for (y in 0 until height) {
            val sy = y - dy
            if (sy !in 0 until height) continue
            val rowOut = y * width; val rowSrc = sy * width
            for (x in 0 until width) {
                val sx = x - dx
                if (sx in 0 until width) out[rowOut + x] = src[rowSrc + sx]
            }
        }
        return out
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
