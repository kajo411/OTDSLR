package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Dedicated on-camera flash renderer.
 *
 * It adds neutral incident light in linear RGB only where the person matte
 * indicates a subject. Optional face boxes provide a gentle priority region;
 * they are not treated as skin segmentation or a depth/normal estimate.
 * The original scene, background, color balance and texture are otherwise kept.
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

                    val shadowResponse = 1f - smoothStep(0.14f, 0.72f, luma)
                    val localUnderexposure = ((0.52f - luma) / 0.52f).coerceIn(0f, 1f)
                    val highlightGuard = 1f - smoothStep(0.60f, 0.94f, luma) * 0.97f

                    val faceWeight = faceWeight(normalizedX[x], ny, faces)
                    val facePriority = 1f + faceWeight * 0.28f
                    val sceneNeed = maxOf(sceneUnderexposure * 0.62f, sceneShadowWeight * 0.72f)
                    val lightEnergy = (safeStrength * (
                        0.016f +
                            shadowResponse * 0.095f +
                            localUnderexposure * 0.032f +
                            sceneNeed * 0.045f
                        ) * facePriority * highlightGuard).coerceIn(0f, 0.155f)

                    if (lightEnergy < 0.0005f) {
                        outputRow[x] = pixel
                        continue
                    }

                    // Neutral flash is additive incident light in linear RGB.
                    // No global EV push, contrast curve, tint, grain or blur.
                    val linearR = srgbToLinear[red]
                    val linearG = srgbToLinear[green]
                    val linearB = srgbToLinear[blue]
                    val litR = (linearR + lightEnergy).coerceIn(0f, 1f)
                    val litG = (linearG + lightEnergy).coerceIn(0f, 1f)
                    val litB = (linearB + lightEnergy).coerceIn(0f, 1f)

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
