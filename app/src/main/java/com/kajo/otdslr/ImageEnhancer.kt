package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Automatic Lightroom-inspired rendering.
 *
 * This is a deterministic on-device photographic pipeline, not a neural
 * generative editor and not an Adobe/ camera-brand profile. It estimates
 * exposure, neutral balance and tonal range from each image, then applies
 * restrained highlight/shadow shaping and adaptive color.
 */
object ImageEnhancer {
    private data class Look(
        val saturation: Float,
        val contrast: Float,
        val warmth: Float,
        val greenBias: Float
    )

    private data class Analysis(
        val exposure: Float,
        val black: Float,
        val white: Float,
        val redGain: Float,
        val greenGain: Float,
        val blueGain: Float
    )

    fun enhance(source: Bitmap, look: String, prompt: String = ""): Bitmap {
        val profile = when (look.uppercase()) {
            "SONY" -> Look(1.015f, 1.015f, 0.000f, 0.000f)
            "CANON" -> Look(1.025f, 1.020f, 0.008f, 0.000f)
            "LEICA" -> Look(0.975f, 1.035f, 0.004f, -0.004f)
            "FUJIFILM" -> Look(1.025f, 1.025f, 0.002f, 0.008f)
            else -> Look(1.010f, 1.015f, 0.000f, 0.000f)
        }

        val analysis = analyze(source)
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val width = source.width
        val height = source.height
        val inputRow = IntArray(width)
        val outputRow = IntArray(width)
        val hsv = FloatArray(3)

        // Slightly soften the automatic correction when the source already has
        // a healthy tonal range; avoid forcing every photo into the same look.
        val exposure = analysis.exposure
        val exposureGain = 2.0.pow(exposure.toDouble()).toFloat()
        val redGain = analysis.redGain
        val greenGain = analysis.greenGain
        val blueGain = analysis.blueGain
        val range = (analysis.white - analysis.black).coerceAtLeast(0.55f)

        for (y in 0 until height) {
            source.getPixels(inputRow, 0, width, 0, y, width, 1)
            for (x in 0 until width) {
                val pixel = inputRow[x]
                val alpha = Color.alpha(pixel)
                var r = (Color.red(pixel) / 255f * redGain * exposureGain).coerceIn(0f, 1.25f)
                var g = (Color.green(pixel) / 255f * greenGain * exposureGain).coerceIn(0f, 1.25f)
                var b = (Color.blue(pixel) / 255f * blueGain * exposureGain).coerceIn(0f, 1.25f)

                // Work on luminance so tonal corrections do not independently
                // stretch RGB channels and introduce unwanted color casts.
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceAtLeast(0.0001f)
                var tone = ((luma - analysis.black) / range).coerceIn(0f, 1f)

                // Lightroom-like restrained basic panel: blacks, shadows,
                // midtone contrast, highlights and whites.
                tone += 0.025f * (1f - tone) * (1f - tone)
                tone = tone.coerceIn(0f, 1f)
                val centered = tone - 0.5f
                tone = (tone + centered * (1f - 2f * abs(centered)) * (profile.contrast - 1f) * 2.2f)
                    .coerceIn(0f, 1f)
                if (tone > 0.72f) {
                    val h = (tone - 0.72f) / 0.28f
                    tone -= 0.045f * h * h
                }
                tone = tone.coerceIn(0f, 1f)

                val scale = tone / luma
                r = (r * scale).coerceIn(0f, 1f)
                g = (g * scale).coerceIn(0f, 1f)
                b = (b * scale).coerceIn(0f, 1f)

                // Gentle look character; keep skin and neutral colors restrained.
                r = (r + profile.warmth).coerceIn(0f, 1f)
                b = (b - profile.warmth).coerceIn(0f, 1f)
                g = (g + profile.greenBias * (g - (r + b) * 0.5f)).coerceIn(0f, 1f)

                val graded = Color.rgb(
                    (r * 255f).roundToInt().coerceIn(0, 255),
                    (g * 255f).roundToInt().coerceIn(0, 255),
                    (b * 255f).roundToInt().coerceIn(0, 255)
                )
                Color.colorToHSV(graded, hsv)

                // Vibrance protects already-saturated colors, unlike a blunt
                // saturation boost. The look adjustment remains deliberately small.
                val saturation = hsv[1]
                val vibrance = 0.10f * (1f - saturation) * (1f - saturation)
                hsv[1] = (saturation * profile.saturation + vibrance).coerceIn(0f, 1f)
                outputRow[x] = Color.HSVToColor(alpha, hsv)
            }
            output.setPixels(outputRow, 0, width, 0, y, width, 1)
        }
        return output
    }

    private fun analyze(bitmap: Bitmap): Analysis {
        val histogram = IntArray(256)
        var samples = 0
        var neutralR = 0.0
        var neutralG = 0.0
        var neutralB = 0.0
        var neutralCount = 0

        // Sample a small regular grid; analysis cost stays low on high-MP photos.
        val stride = max(1, max(bitmap.width, bitmap.height) / 256)
        val row = IntArray(bitmap.width)
        var y = 0
        while (y < bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            var x = 0
            while (x < bitmap.width) {
                val pixel = row[x]
                val r = Color.red(pixel) / 255f
                val g = Color.green(pixel) / 255f
                val b = Color.blue(pixel) / 255f
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                histogram[(luma * 255f).roundToInt()]++
                samples++

                val maxChannel = max(r, max(g, b))
                val minChannel = min(r, min(g, b))
                // Only use plausible neutral midtones for a conservative WB estimate.
                if (luma in 0.18f..0.82f && maxChannel > 0.04f &&
                    (maxChannel - minChannel) / maxChannel < 0.16f
                ) {
                    neutralR += r
                    neutralG += g
                    neutralB += b
                    neutralCount++
                }
                x += stride
            }
            y += stride
        }

        fun percentile(fraction: Float): Float {
            if (samples == 0) return fraction
            val target = (samples * fraction).roundToInt().coerceIn(0, samples - 1)
            var accumulated = 0
            for (i in histogram.indices) {
                accumulated += histogram[i]
                if (accumulated > target) return i / 255f
            }
            return 1f
        }

        val median = percentile(0.50f).coerceAtLeast(0.08f)
        val black = percentile(0.005f).coerceIn(0f, 0.12f)
        val white = percentile(0.995f).coerceIn(0.82f, 1f)
        // Move the median gently toward a natural midtone, not a fixed exposure.
        val exposure = (ln(0.42f / median) / ln(2f) * 0.55f).coerceIn(-0.45f, 0.45f)

        var redGain = 1f
        var greenGain = 1f
        var blueGain = 1f
        if (neutralCount >= max(24, samples / 250)) {
            val avgR = neutralR / neutralCount
            val avgG = neutralG / neutralCount
            val avgB = neutralB / neutralCount
            val neutral = (avgR + avgG + avgB) / 3.0
            if (neutral > 0.04) {
                // Blend only 22% of the gray-world estimate to avoid neutralizing
                // intentional warm/cool lighting and colored scenes.
                redGain = (neutral / avgR).toFloat().pow(0.22f).coerceIn(0.94f, 1.06f)
                greenGain = (neutral / avgG).toFloat().pow(0.22f).coerceIn(0.94f, 1.06f)
                blueGain = (neutral / avgB).toFloat().pow(0.22f).coerceIn(0.94f, 1.06f)
            }
        }

        return Analysis(exposure, black, white, redGain, greenGain, blueGain)
    }
}
