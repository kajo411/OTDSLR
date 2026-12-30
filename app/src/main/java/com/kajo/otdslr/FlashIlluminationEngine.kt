package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Dedicated on-camera flash renderer.
 *
 * It applies a stronger multiplicative direct-flash response in linear RGB only
 * where the person matte indicates a subject. Optional face boxes provide a priority region;
 * they are not treated as skin segmentation or a depth/normal estimate.
 * Background pixels remain untouched; highlight protection preserves subject color and texture.
 */
internal object FlashIlluminationEngine {
    private const val LUT_SIZE = 4096

    private val srgbToLinear = FloatArray(256) { index ->
        val value = index / 255f
        if (value <= 0.04045f) value / 12.92f
        else (((value + 0.055f) / 1.055f).toDouble().pow(2.4)).toFloat()
    }

    private val linearToSrgb = IntArray(LUT_SIZE + 1) { index ->
        val value = index.toFloat() / LUT_SIZE
        val srgb = if (value <= 0.0031308f) value * 12.92f
        else (1.055 * value.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
        (srgb * 255f).roundToInt().coerceIn(0, 255)
    }

    suspend fun render(
        source: Bitmap,
        mask: SubjectRelight.MaskData,
        faces: List<SubjectRelight.FaceRegion>,
        depth: NeuralDepthEstimator.DepthMap?,
        strength: Float,
        subjectLuma: Float,
        subjectShadowRatio: Float
    ): Bitmap {
        require(!source.isRecycled) { "The source photo is no longer available." }
        require(mask.values.size == mask.width * mask.height) { "The subject mask is invalid." }

        val width = source.width
        val height = source.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val inputRow = IntArray(width)
        val outputRow = IntArray(width)
        val maskX0 = IntArray(width)
        val maskX1 = IntArray(width)
        val maskFx = FloatArray(width)
        val normalizedX = FloatArray(width)

        for (x in 0 until width) {
            val nx = x.toFloat() / (width - 1).coerceAtLeast(1)
            normalizedX[x] = nx
            val mx = nx * (mask.width - 1)
            val x0 = mx.toInt().coerceIn(0, mask.width - 1)
            maskX0[x] = x0
            maskX1[x] = (x0 + 1).coerceAtMost(mask.width - 1)
            maskFx[x] = (mx - x0).coerceIn(0f, 1f)
        }

        val safeStrength = strength.coerceIn(0f, 1f)
        val sceneUnderexposure = ((0.54f - subjectLuma) / 0.48f).coerceIn(0f, 1f)
        val sceneShadowWeight = subjectShadowRatio.coerceIn(0f, 0.70f)

        // Estimate the illuminated target from the person matte. The virtual
        // flashlight sits outside the image plane and aims toward this target.
        // This is a 2D beam projection, not a claim of recovered scene depth.
        var matteWeight = 0f
        var matteCenterX = 0f
        var matteCenterY = 0f
        var minMaskX = mask.width
        var maxMaskX = 0
        var minMaskY = mask.height
        var maxMaskY = 0
        for (my in 0 until mask.height) {
            for (mx in 0 until mask.width) {
                val weight = smoothStep(0.18f, 0.82f, mask.values[my * mask.width + mx])
                if (weight > 0.02f) {
                    matteWeight += weight
                    matteCenterX += (mx.toFloat() / (mask.width - 1).coerceAtLeast(1)) * weight
                    matteCenterY += (my.toFloat() / (mask.height - 1).coerceAtLeast(1)) * weight
                    minMaskX = minOf(minMaskX, mx)
                    maxMaskX = maxOf(maxMaskX, mx)
                    minMaskY = minOf(minMaskY, my)
                    maxMaskY = maxOf(maxMaskY, my)
                }
            }
        }
        val matteCenterValid = matteWeight > 1f
        val subjectCenterX = if (faces.isNotEmpty()) faces.map { it.centerX }.average().toFloat()
            else if (matteCenterValid) matteCenterX / matteWeight else 0.5f
        val subjectCenterY = if (faces.isNotEmpty()) faces.map { it.centerY }.average().toFloat()
            else if (matteCenterValid) matteCenterY / matteWeight else 0.5f
        val subjectHalfWidth = if (matteCenterValid)
            ((maxMaskX - minMaskX).toFloat() / (mask.width - 1).coerceAtLeast(1) * 0.5f)
        else 0.28f
        val subjectHalfHeight = if (matteCenterValid)
            ((maxMaskY - minMaskY).toFloat() / (mask.height - 1).coerceAtLeast(1) * 0.5f)
        else 0.36f
        val beamRadiusX = (subjectHalfWidth * 1.95f).coerceIn(0.34f, 0.72f)
        val beamRadiusY = (subjectHalfHeight * 1.85f).coerceIn(0.38f, 0.78f)

        try {
            for (y in 0 until height) {
                if (y % 8 == 0) currentCoroutineContext().ensureActive()
                source.getPixels(inputRow, 0, width, 0, y, width, 1)

                val ny = y.toFloat() / (height - 1).coerceAtLeast(1)
                val my = ny * (mask.height - 1)
                val y0 = my.toInt().coerceIn(0, mask.height - 1)
                val y1 = (y0 + 1).coerceAtMost(mask.height - 1)
                val fy = (my - y0).coerceIn(0f, 1f)
                val maskRow0 = y0 * mask.width
                val maskRow1 = y1 * mask.width

                for (x in 0 until width) {
                    val pixel = inputRow[x]
                    val alpha = Color.alpha(pixel)
                    val red = Color.red(pixel)
                    val green = Color.green(pixel)
                    val blue = Color.blue(pixel)

                    val fx = maskFx[x]
                    val x0 = maskX0[x]
                    val x1 = maskX1[x]
                    val top = mask.values[maskRow0 + x0] * (1f - fx) +
                        mask.values[maskRow0 + x1] * fx
                    val bottom = mask.values[maskRow1 + x0] * (1f - fx) +
                        mask.values[maskRow1 + x1] * fx
                    val confidence = (top * (1f - fy) + bottom * fy).coerceIn(0f, 1f)
                    val subjectMatte = smoothStep(0.10f, 0.88f, confidence)

                    if (subjectMatte < 0.002f) {
                        outputRow[x] = pixel
                        continue
                    }

                    val r = red / 255f
                    val g = green / 255f
                    val b = blue / 255f
                    val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b)
                        .coerceIn(0f, 1f)

                    val shadowResponse = 1f - smoothStep(0.10f, 0.76f, luma)
                    val localUnderexposure = ((0.62f - luma) / 0.62f).coerceIn(0f, 1f)
                    // Protect already-bright skin, lamps and reflective objects from clipping.
                    val highlightGuard = 1f - smoothStep(0.58f, 0.93f, luma) * 0.94f

                    val faceRegion = faceWeight(normalizedX[x], ny, faces)
                    // Project a broad flashlight cone from just outside the frame toward
                    // the detected subject. A soft elliptical beam gives a central hotspot
                    // and gradual penumbra instead of a uniform subject-wide exposure lift.
                    val beamDx = (normalizedX[x] - subjectCenterX) / beamRadiusX
                    val beamDy = (ny - subjectCenterY) / beamRadiusY
                    val beamRadius = sqrt(beamDx * beamDx + beamDy * beamDy)
                    val beamProfile = 1f - smoothStep(0.58f, 1.42f, beamRadius)
                    val beamContribution = 0.48f + beamProfile * 0.52f

                    // Reconstruct an approximate camera-space point from neural relative
                    // inverse depth. Surface normals are derived from neighboring 3D points.
                    // This is monocular pseudo-geometry, not metric reconstruction.
                    var normalLightFactor = 0.78f
                    var distanceAttenuation = 1f
                    if (depth != null && depth.values.size == depth.width * depth.height) {
                        val centerDepth = sampleDepth(depth, normalizedX[x], ny)
                        val leftDepth = sampleDepth(depth, normalizedX[x] - 1f / width, ny)
                        val rightDepth = sampleDepth(depth, normalizedX[x] + 1f / width, ny)
                        val topDepth = sampleDepth(depth, normalizedX[x], ny - 1f / height)
                        val bottomDepth = sampleDepth(depth, normalizedX[x], ny + 1f / height)
                        // MiDaS output is relative inverse depth: brighter is nearer.
                        val z = 0.22f + (1f - centerDepth) * 0.82f
                        val dzdx = ((1f - rightDepth) - (1f - leftDepth)) * 1.65f
                        val dzdy = ((1f - bottomDepth) - (1f - topDepth)) * 1.65f
                        var nx = -dzdx
                        var nyNormal = -dzdy
                        var nz = -1f
                        val normalLength = sqrt(nx * nx + nyNormal * nyNormal + nz * nz).coerceAtLeast(1e-4f)
                        nx /= normalLength
                        nyNormal /= normalLength
                        nz /= normalLength

                        // A broad camera-adjacent point light, slightly above the optical axis.
                        val px = (normalizedX[x] - 0.5f) * 2f
                        val py = (ny - 0.48f) * 2f
                        val lx = -px * 0.42f
                        val ly = -py * 0.42f - 0.10f
                        val lz = -1.45f - z
                        val lightLength = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
                        val lambert = ((nx * lx + nyNormal * ly + nz * lz) / lightLength).coerceIn(0f, 1f)
                        normalLightFactor = (0.42f + lambert * 0.58f).coerceIn(0.42f, 1f)
                        val distanceSquared = lx * lx + ly * ly + lz * lz
                        distanceAttenuation = (1f / (1f + distanceSquared * 0.075f)).coerceIn(0.72f, 1f)
                    }

                    // Direct flash prioritizes the face without creating a hard face-shaped mask.
                    val facePriority = 1f + faceRegion * 0.42f
                    val sceneNeed = maxOf(sceneUnderexposure * 0.78f, sceneShadowWeight * 0.86f)
                    // Neural depth-derived normal response modulates the virtual light in
                    // linear RGB, preserving the original material texture and color ratios.
                    val flashGain = (safeStrength * (
                        0.16f +
                            sceneNeed * 0.54f +
                            shadowResponse * 0.22f +
                            localUnderexposure * 0.14f
                        ) * facePriority * beamContribution * normalLightFactor *
                        distanceAttenuation * highlightGuard).coerceIn(0f, 0.82f)

                    if (flashGain < 0.001f) {
                        outputRow[x] = pixel
                        continue
                    }

                    val linearR = srgbToLinear[red]
                    val linearG = srgbToLinear[green]
                    val linearB = srgbToLinear[blue]
                    // Compress only the top end of the flash response; retain channel ratios
                    // so the subject keeps its original color rather than turning grey-white.
                    val gain = 1f + flashGain
                    val litR = (linearR * gain).coerceIn(0f, 1f)
                    val litG = (linearG * gain).coerceIn(0f, 1f)
                    val litB = (linearB * gain).coerceIn(0f, 1f)

                    val outR = linearToSrgb[(litR * LUT_SIZE).roundToInt()]
                    val outG = linearToSrgb[(litG * LUT_SIZE).roundToInt()]
                    val outB = linearToSrgb[(litB * LUT_SIZE).roundToInt()]

                    outputRow[x] = Color.argb(
                        alpha,
                        (red + (outR - red) * subjectMatte).roundToInt().coerceIn(0, 255),
                        (green + (outG - green) * subjectMatte).roundToInt().coerceIn(0, 255),
                        (blue + (outB - blue) * subjectMatte).roundToInt().coerceIn(0, 255)
                    )
                }
                output.setPixels(outputRow, 0, width, 0, y, width, 1)
            }
            return output
        } catch (error: Exception) {
            if (!output.isRecycled) output.recycle()
            throw error
        }
    }

    private fun sampleDepth(depth: NeuralDepthEstimator.DepthMap, x: Float, y: Float): Float {
        val px = x.coerceIn(0f, 1f) * (depth.width - 1)
        val py = y.coerceIn(0f, 1f) * (depth.height - 1)
        val x0 = px.toInt().coerceIn(0, depth.width - 1)
        val y0 = py.toInt().coerceIn(0, depth.height - 1)
        val x1 = (x0 + 1).coerceAtMost(depth.width - 1)
        val y1 = (y0 + 1).coerceAtMost(depth.height - 1)
        val fx = px - x0
        val fy = py - y0
        val a = depth.values[y0 * depth.width + x0] * (1f - fx) +
            depth.values[y0 * depth.width + x1] * fx
        val b = depth.values[y1 * depth.width + x0] * (1f - fx) +
            depth.values[y1 * depth.width + x1] * fx
        return (a * (1f - fy) + b * fy).coerceIn(0f, 1f)
    }

    private fun faceWeight(x: Float, y: Float, faces: List<SubjectRelight.FaceRegion>): Float {
        var best = 0f
        for (face in faces) {
            val dx = (x - face.centerX) / face.halfWidth.coerceAtLeast(0.001f)
            val dy = (y - face.centerY) / face.halfHeight.coerceAtLeast(0.001f)
            val normalizedDistance = dx * dx + dy * dy
            best = maxOf(best, 1f - smoothStep(0.72f, 1.12f, normalizedDistance))
        }
        return best.coerceIn(0f, 1f)
    }

    private fun smoothStep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
