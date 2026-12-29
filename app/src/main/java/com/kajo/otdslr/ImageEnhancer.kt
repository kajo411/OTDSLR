package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fast one-pass Lightroom-inspired auto grade with one Leica-inspired look.
 * Uses a compact native Canvas color transform instead of a Kotlin per-pixel
 * loop, keeping high-resolution edits responsive and preserving source detail.
 */
object ImageEnhancer {
    private data class AutoStats(
        val exposure: Float,
        val redGain: Float,
        val greenGain: Float,
        val blueGain: Float
    )

    fun enhance(source: Bitmap, look: String, prompt: String = ""): Bitmap {
        val stats = analyze(source)
        val exposureGain = (2.0.powSafe(stats.exposure)).coerceIn(0.78f, 1.28f)
        val contrast = 1.045f
        val saturation = 0.965f
        val warmth = 0.006f

        val lr = stats.redGain * exposureGain
        val lg = stats.greenGain * exposureGain
        val lb = stats.blueGain * exposureGain
        val invSat = 1f - saturation
        val lumR = 0.2126f * invSat
        val lumG = 0.7152f * invSat
        val lumB = 0.0722f * invSat
        val offset = 128f * (1f - contrast)

        val matrix = ColorMatrix(floatArrayOf(
            (lumR + saturation) * lr * contrast, lumG * lr * contrast, lumB * lr * contrast, 0f, offset + warmth * 255f,
            lumR * lg * contrast, (lumG + saturation) * lg * contrast, lumB * lg * contrast, 0f, offset,
            lumR * lb * contrast, lumG * lb * contrast, (lumB + saturation) * lb * contrast, 0f, offset - warmth * 255f,
            0f, 0f, 0f, 1f, 0f
        ))

        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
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
        // Restrained gray-world correction; never aggressively neutralize scene lighting.
        val redGain = (neutral / avgR).toFloat().powSafe(0.12f).coerceIn(0.97f, 1.03f)
        val greenGain = (neutral / avgG).toFloat().powSafe(0.12f).coerceIn(0.97f, 1.03f)
        val blueGain = (neutral / avgB).toFloat().powSafe(0.12f).coerceIn(0.97f, 1.03f)
        return AutoStats(exposure, redGain, greenGain, blueGain)
    }

    private fun Double.powSafe(power: Float): Float =
        kotlin.math.pow(power.toDouble()).toFloat()

    private fun Double.powSafe(power: Double): Float =
        kotlin.math.pow(power).toFloat()

    private fun Double.powSafe(exponent: Float): Float =
        this.powSafe(exponent.toDouble())
}
