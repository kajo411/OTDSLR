package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Lightroom-inspired local rendering pipeline for decoded bitmap photos.
 *
 * Stages are deliberately separated:
 * 1) automatic exposure and restrained white-balance correction,
 * 2) a gentle photographic tone curve with highlight roll-off and shadow lift,
 * 3) one selected creative rendering profile (Leica-inspired or portrait).
 *
 * This operates on decoded RGB images, not camera RAW sensor data.
 */
object ImageEnhancer {
    private data class AutoStats(
        val exposure: Float,
        val redGain: Float,
        val greenGain: Float,
        val blueGain: Float
    )

    fun enhance(
        source: Bitmap,
        look: String,
        prompt: String = "",
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Bitmap {
        val portrait = look.equals("LEICA_PORTRAIT", ignoreCase = true)
        onProgress(0.22f, "Measuring exposure and white balance")
        val stats = analyze(source)
        onProgress(0.34f, "Correcting exposure and color temperature")
        val exposureGain = 2.0.pow(stats.exposure.toDouble()).toFloat().coerceIn(0.78f, 1.28f)

        // Keep the base correction neutral. The creative profile is applied once,
        // after the Lightroom-inspired tonal foundation, so presets do not stack.
        val contrast = if (portrait) 1.035f else 1.045f
        val saturation = if (portrait) 0.955f else 0.975f
        val shadowLift = if (portrait) 0.020f else 0.012f
        val highlightRollOff = if (portrait) 0.075f else 0.055f
        val warmth = if (portrait) 0.0018f else 0.0010f

        val redLut = buildToneLut(stats.redGain * exposureGain, contrast, shadowLift, highlightRollOff)
        val greenLut = buildToneLut(stats.greenGain * exposureGain, contrast, shadowLift, highlightRollOff)
        val blueLut = buildToneLut(stats.blueGain * exposureGain, contrast, shadowLift, highlightRollOff)

        onProgress(0.48f, "Building tone curve and highlight protection")
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(source.width)
        for (y in 0 until source.height) {
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                var r = redLut[Color.red(pixel)]
                var g = greenLut[Color.green(pixel)]
                var b = blueLut[Color.blue(pixel)]

                val luma = (54 * r + 183 * g + 19 * b + 128) shr 8
                r = (luma + (r - luma) * saturation).roundToInt().coerceIn(0, 255)
                g = (luma + (g - luma) * saturation).roundToInt().coerceIn(0, 255)
                b = (luma + (b - luma) * saturation).roundToInt().coerceIn(0, 255)

                // A restrained Leica-inspired warmth; portrait strength is lower
                // to avoid pushing natural skin tones orange.
                r = (r + warmth * 255f).roundToInt().coerceIn(0, 255)
                b = (b - warmth * 170f).roundToInt().coerceIn(0, 255)
                row[x] = Color.argb(alpha, r, g, b)
            }
            output.setPixels(row, 0, source.width, 0, y, source.width, 1)
            if (y % 24 == 0 || y == source.height - 1) {
                val fraction = (y + 1f) / source.height.coerceAtLeast(1)
                val progress = 0.52f + fraction * 0.43f
                val stage = if (portrait) "Applying Leica portrait color profile" else "Applying Leica-inspired camera color"
                onProgress(progress, stage)
            }
        }
        onProgress(0.98f, "Finalizing image")
        return output
    }

    private fun buildToneLut(
        channelGain: Float,
        contrast: Float,
        shadowLift: Float,
        highlightRollOff: Float
    ): IntArray {
        return IntArray(256) { index ->
            var value = (index / 255f * channelGain).coerceIn(0f, 1f)
            value = ((value - 0.45f) * contrast + 0.45f).coerceIn(0f, 1f)

            if (value < 0.48f) {
                val depth = (0.48f - value) / 0.48f
                value += shadowLift * depth * depth
            }

            if (value > 0.70f) {
                val highlight = ((value - 0.70f) / 0.30f).coerceIn(0f, 1f)
                value -= highlightRollOff * highlight * highlight * 0.30f
            }

            // Very gentle S-curve for midtone separation, avoiding crushed blacks.
            val midtoneShape = (value - 0.5f) * (1f - abs(2f * value - 1f))
            value = (value + midtoneShape * 0.035f).coerceIn(0f, 1f)
            (value * 255f).roundToInt().coerceIn(0, 255)
        }
    }

    private fun analyze(bitmap: Bitmap): AutoStats {
        val maxSide = 192
        val scale = min(1f, maxSide.toFloat() / max(bitmap.width, bitmap.height))
        val sample = if (scale < 1f) Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true
        ) else bitmap

        var totalLuma = 0.0
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var count = 0
        val row = IntArray(sample.width)
        for (y in 0 until sample.height) {
            sample.getPixels(row, 0, sample.width, 0, y, sample.width, 1)
            for (pixel in row) {
                val r = Color.red(pixel) / 255.0
                val g = Color.green(pixel) / 255.0
                val b = Color.blue(pixel) / 255.0
                totalLuma += 0.2126 * r + 0.7152 * g + 0.0722 * b
                red += r
                green += g
                blue += b
                count++
            }
        }
        if (sample !== bitmap) sample.recycle()

        val n = count.coerceAtLeast(1)
        val meanLuma = (totalLuma / n).toFloat().coerceAtLeast(0.06f)
        val exposure = (kotlin.math.ln(0.43f / meanLuma) / kotlin.math.ln(2f) * 0.38f)
            .coerceIn(-0.35f, 0.35f)

        val avgR = (red / n).coerceAtLeast(0.04)
        val avgG = (green / n).coerceAtLeast(0.04)
        val avgB = (blue / n).coerceAtLeast(0.04)
        val neutral = (avgR + avgG + avgB) / 3.0
        // Restrained gray-world correction; preserve intentional ambient lighting.
        val redGain = (neutral / avgR).pow(0.12).toFloat().coerceIn(0.97f, 1.03f)
        val greenGain = (neutral / avgG).pow(0.12).toFloat().coerceIn(0.97f, 1.03f)
        val blueGain = (neutral / avgB).pow(0.12).toFloat().coerceIn(0.97f, 1.03f)
        return AutoStats(exposure, redGain, greenGain, blueGain)
    }
}
