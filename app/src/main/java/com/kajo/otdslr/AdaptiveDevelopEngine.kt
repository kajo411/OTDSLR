package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * Conservative automatic develop analysis shared by every creative camera look.
 *
 * This is a deterministic on-device heuristic, not a trained AI model or RAW
 * reconstruction. It measures a small sample and makes bounded corrections so
 * a creative profile does not blindly apply the same development to every scene.
 */
internal object AdaptiveDevelopEngine {
    data class Decision(
        val exposureGain: Float,
        val contrastScale: Float,
        val saturationScale: Float,
        val shadowLift: Float,
        val highlightCompression: Float
    )

    fun analyze(source: Bitmap): Decision {
        val maxSide = 256
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val sample = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else source

        val histogram = IntArray(256)
        val row = IntArray(sample.width)
        var sum = 0.0
        var sumChroma = 0.0
        var count = 0
        var clippedHighlights = 0
        var clippedShadows = 0
        try {
            for (y in 0 until sample.height) {
                sample.getPixels(row, 0, sample.width, 0, y, sample.width, 1)
                for (pixel in row) {
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    val luma = ((54 * r + 183 * g + 19 * b + 128) shr 8).coerceIn(0, 255)
                    histogram[luma]++
                    sum += luma / 255.0
                    sumChroma += (maxOf(r, g, b) - minOf(r, g, b)) / 255.0
                    if (luma >= 250) clippedHighlights++
                    if (luma <= 5) clippedShadows++
                    count++
                }
            }
        } finally {
            if (sample !== source && !sample.isRecycled) sample.recycle()
        }

        if (count == 0) return Decision(1f, 1f, 1f, 0f, 0f)

        fun percentile(fraction: Float): Float {
            val target = (count * fraction).toInt().coerceIn(0, count - 1)
            var accumulated = 0
            for (i in histogram.indices) {
                accumulated += histogram[i]
                if (accumulated > target) return i / 255f
            }
            return 1f
        }

        val mean = (sum / count).toFloat()
        val p10 = percentile(0.10f)
        val p50 = percentile(0.50f)
        val p90 = percentile(0.90f)
        val chroma = (sumChroma / count).toFloat()
        val highlightClip = clippedHighlights.toFloat() / count
        val shadowClip = clippedShadows.toFloat() / count

        // Median is more robust than a global mean for scenes with bright skies,
        // lamps, or large dark foregrounds. Hard limits prevent dramatic shifts.
        var exposureStops = ((0.43f - p50) * 0.72f).coerceIn(-0.24f, 0.24f)
        if (highlightClip > 0.012f || p90 > 0.94f) {
            exposureStops = minOf(exposureStops, 0.035f)
        }
        if (shadowClip > 0.16f && p50 < 0.42f) {
            exposureStops = maxOf(exposureStops, -0.035f)
        }
        val exposureGain = Math.pow(2.0, exposureStops.toDouble()).toFloat()

        val tonalRange = (p90 - p10).coerceIn(0f, 1f)
        val contrastScale = when {
            tonalRange < 0.34f -> 1.018f
            tonalRange > 0.78f -> 0.985f
            else -> 1f
        }
        val saturationScale = when {
            chroma > 0.34f -> 0.975f
            chroma < 0.12f -> 1.018f
            else -> 1f
        }
        val shadowLift = if (p10 < 0.12f && shadowClip < 0.10f) 0.0035f else 0f
        val highlightCompression = if (p90 > 0.82f || highlightClip > 0.004f) {
            0.012f + (p90 - 0.82f).coerceIn(0f, 0.16f) * 0.045f
        } else 0f

        return Decision(
            exposureGain = exposureGain.coerceIn(0.85f, 1.18f),
            contrastScale = contrastScale,
            saturationScale = saturationScale,
            shadowLift = shadowLift,
            highlightCompression = highlightCompression.coerceIn(0f, 0.02f)
        )
    }
}
