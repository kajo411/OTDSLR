package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Directional direct-flash renderer.
 *
 * The person matte gates illumination, while relative neural depth supplies a
 * conservative 2.5D surface-normal cue. This is not metric 3D reconstruction.
 * Ambient pixels outside the subject matte are preserved.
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
        val depthStepX = if (depth != null) 1f / (depth.width - 1).coerceAtLeast(1) else 0f
        val depthStepY = if (depth != null) 1f / (depth.height - 1).coerceAtLeast(1) else 0f
        val depthSlopeScaleX = if (depth != null) (depth.width - 1) * 0.5f * 0.55f else 0f
        val depthSlopeScaleY = if (depth != null) (depth.height - 1) * 0.5f * 0.55f else 0f
        val sceneNeed = maxOf(
            ((0.56f - subjectLuma) / 0.50f).coerceIn(0f, 1f) * 0.78f,
            subjectShadowRatio.coerceIn(0f, 0.70f) * 0.90f
        )

        // Find the subject bounds so the projected beam is shaped around the person,
        // not spread uniformly across the entire frame.
        var matteWeight = 0f
        var matteCenterX = 0f
        var matteCenterY = 0f
        var minMaskX = mask.width
        var maxMaskX = 0
        var minMaskY = mask.height
        var maxMaskY = 0
        for (my in 0 until mask.height) {
            for (mx in 0 until mask.width) {
                val weight = smoothStep(0.20f, 0.84f, mask.values[my * mask.width + mx])
                if (weight > 0.025f) {
                    matteWeight += weight
                    matteCenterX += mx.toFloat() / (mask.width - 1).coerceAtLeast(1) * weight
                    matteCenterY += my.toFloat() / (mask.height - 1).coerceAtLeast(1) * weight
                    minMaskX = minOf(minMaskX, mx)
                    maxMaskX = maxOf(maxMaskX, mx)
                    minMaskY = minOf(minMaskY, my)
                    maxMaskY = maxOf(maxMaskY, my)
                }
            }
        }
        val validMatte = matteWeight > 1f
        val centerX = if (faces.isNotEmpty()) faces.map { it.centerX }.average().toFloat()
            else if (validMatte) matteCenterX / matteWeight else 0.5f
        val centerY = if (faces.isNotEmpty()) faces.map { it.centerY }.average().toFloat()
            else if (validMatte) matteCenterY / matteWeight else 0.46f
        val halfW = if (validMatte)
            ((maxMaskX - minMaskX).toFloat() / (mask.width - 1).coerceAtLeast(1) * 0.5f)
        else 0.24f
        val halfH = if (validMatte)
            ((maxMaskY - minMaskY).toFloat() / (mask.height - 1).coerceAtLeast(1) * 0.5f)
        else 0.34f
        val beamRadiusX = (halfW * 1.55f).coerceIn(0.24f, 0.62f)
        val beamRadiusY = (halfH * 1.48f).coerceIn(0.28f, 0.68f)

        try {
            for (y in 0 until height) {
                if (y % 8 == 0) currentCoroutineContext().ensureActive()
                source.getPixels(inputRow, 0, width, 0, y, width, 1)
                val py = y.toFloat() / (height - 1).coerceAtLeast(1)
                val maskY = py * (mask.height - 1)
                val y0 = maskY.toInt().coerceIn(0, mask.height - 1)
                val y1 = (y0 + 1).coerceAtMost(mask.height - 1)
                val fy = (maskY - y0).coerceIn(0f, 1f)
                val row0 = y0 * mask.width
                val row1 = y1 * mask.width

                for (x in 0 until width) {
                    val pixel = inputRow[x]
                    val alpha = Color.alpha(pixel)
                    val red = Color.red(pixel)
                    val green = Color.green(pixel)
                    val blue = Color.blue(pixel)

                    val fx = maskFx[x]
                    val x0 = maskX0[x]
                    val x1 = maskX1[x]
                    val top = mask.values[row0 + x0] * (1f - fx) + mask.values[row0 + x1] * fx
                    val bottom = mask.values[row1 + x0] * (1f - fx) + mask.values[row1 + x1] * fx
                    val matte = smoothStep(0.10f, 0.88f, (top * (1f - fy) + bottom * fy).coerceIn(0f, 1f))
                    if (matte < 0.002f) {
                        outputRow[x] = pixel
                        continue
                    }

                    val r = red / 255f
                    val g = green / 255f
                    val b = blue / 255f
                    val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                    val shadow = 1f - smoothStep(0.12f, 0.72f, luma)
                    val underexposure = ((0.64f - luma) / 0.64f).coerceIn(0f, 1f)
                    val highlightGuard = 1f - smoothStep(0.62f, 0.94f, luma) * 0.96f

                    // Concentrated hotspot with a real penumbra; the beam no longer
                    // contributes a large constant lift over the whole subject.
                    val dx = (normalizedX[x] - centerX) / beamRadiusX
                    val dy = (py - centerY) / beamRadiusY
                    val radius = sqrt(dx * dx + dy * dy)
                    val beam = 0.04f + 0.96f * (1f - smoothStep(0.58f, 1.35f, radius))

                    var diffuse = 0.68f
                    var specular = 0f
                    var distanceFalloff = 1f
                    if (depth != null && depth.values.size == depth.width * depth.height) {
                        val d = sampleDepth(depth, normalizedX[x], py)
                        // Sample adjacent depth pixels, not adjacent source pixels. The old
                        // source-pixel step was far too small at full photo resolution,
                        // collapsing estimated normals toward a flat front-facing plane.
                        val dl = sampleDepth(depth, normalizedX[x] - depthStepX, py)
                        val dr = sampleDepth(depth, normalizedX[x] + depthStepX, py)
                        val dt = sampleDepth(depth, normalizedX[x], py - depthStepY)
                        val db = sampleDepth(depth, normalizedX[x], py + depthStepY)

                        // Convert one-pixel central differences into normalized-frame slopes.
                        // MiDaS depth is relative, so the gain remains conservative.
                        val dzdx = ((1f - dr) - (1f - dl)) * depthSlopeScaleX
                        val dzdy = ((1f - db) - (1f - dt)) * depthSlopeScaleY
                        var nx = -dzdx
                        var ny = -dzdy
                        var nz = -1f
                        val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
                        nx /= nLen
                        ny /= nLen
                        nz /= nLen

                        // Camera-adjacent key light, slightly above and camera-left.
                        // The vector is kept in the same approximate camera space as the normal.
                        val lx0 = -0.24f
                        val ly0 = -0.18f
                        val lz0 = -1f
                        val lLen = sqrt(lx0 * lx0 + ly0 * ly0 + lz0 * lz0)
                        val lambert = ((nx * lx0 + ny * ly0 + nz * lz0) / lLen).coerceIn(0f, 1f)
                        diffuse = (0.08f + lambert * 0.92f).coerceIn(0.08f, 1f)

                        // Specular response peaks when the surface normal faces the light.
                        // Use the same surface-to-light vector as Lambert; the previous
                        // inverted vector suppressed the cue on camera-facing surfaces.
                        specular = smoothStep(0.90f, 0.995f, lambert) * 0.035f

                        // Relative depth is not metric; use only a subtle near/far attenuation.
                        distanceFalloff = (0.90f + d * 0.10f).coerceIn(0.90f, 1f)
                    }

                    val face = faceWeight(normalizedX[x], py, faces)
                    val facePriority = 1f + face * 0.24f
                    val flashEnergy = safeStrength * (
                        0.10f + sceneNeed * 0.62f + shadow * 0.20f + underexposure * 0.10f
                    )
                    val directionalGain = flashEnergy * beam * diffuse * distanceFalloff * facePriority
                    val gain = (directionalGain * highlightGuard + specular * safeStrength * face * highlightGuard)
                        .coerceIn(0f, 0.92f)

                    if (gain < 0.001f) {
                        outputRow[x] = pixel
                        continue
                    }

                    val linearR = srgbToLinear[red]
                    val linearG = srgbToLinear[green]
                    val linearB = srgbToLinear[blue]
                    // Soft shoulder in linear light prevents clipping while retaining color ratios.
                    fun illuminate(value: Float): Int {
                        val exposed = value * (1f + gain)
                        val rolled = if (exposed <= 0.78f) exposed
                            else 0.78f + (exposed - 0.78f) / (1f + (exposed - 0.78f) * 1.8f)
                        return linearToSrgb[(rolled.coerceIn(0f, 1f) * LUT_SIZE).roundToInt()]
                    }
                    val outR = illuminate(linearR)
                    val outG = illuminate(linearG)
                    val outB = illuminate(linearB)

                    outputRow[x] = Color.argb(
                        alpha,
                        (red + (outR - red) * matte).roundToInt().coerceIn(0, 255),
                        (green + (outG - green) * matte).roundToInt().coerceIn(0, 255),
                        (blue + (outB - blue) * matte).roundToInt().coerceIn(0, 255)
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
        val a = depth.values[y0 * depth.width + x0] * (1f - fx) + depth.values[y0 * depth.width + x1] * fx
        val b = depth.values[y1 * depth.width + x0] * (1f - fx) + depth.values[y1 * depth.width + x1] * fx
        return (a * (1f - fy) + b * fy).coerceIn(0f, 1f)
    }

    private fun faceWeight(x: Float, y: Float, faces: List<SubjectRelight.FaceRegion>): Float {
        var best = 0f
        for (face in faces) {
            val dx = (x - face.centerX) / face.halfWidth.coerceAtLeast(0.001f)
            val dy = (y - face.centerY) / face.halfHeight.coerceAtLeast(0.001f)
            best = maxOf(best, 1f - smoothStep(0.72f, 1.12f, dx * dx + dy * dy))
        }
        return best.coerceIn(0f, 1f)
    }

    private fun smoothStep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
