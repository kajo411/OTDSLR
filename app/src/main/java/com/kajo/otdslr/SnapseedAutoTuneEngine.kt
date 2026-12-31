package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Automatic Snapseed-style Tune Image parameter engine.
 *
 * It analyzes a reduced sample, then returns restrained parameter values for
 * the existing full-resolution renderer. No source pixels are modified here.
 * Values are deliberately bounded to avoid destructive one-tap corrections.
 */
internal object SnapseedAutoTuneEngine {
    data class Decision(
        val exposureEv: Float,
        val brightnessEv: Float,
        val contrastScale: Float,
        val saturationScale: Float,
        val ambienceContrast: Float,
        val shadowLift: Float,
        val highlightCompression: Float,
        val warmthBias: Float,
        val parameters: Map<String, Float>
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
        var count = 0
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var chroma = 0.0
        var clippedHighlights = 0
        var crushedShadows = 0
        try {
            for (y in 0 until sample.height) {
                sample.getPixels(row, 0, sample.width, 0, y, sample.width, 1)
                for (pixel in row) {
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    val luma = ((54 * r + 183 * g + 19 * b + 128) shr 8).coerceIn(0, 255)
                    histogram[luma]++
                    red += r
                    green += g
                    blue += b
                    chroma += (maxOf(r, g, b) - minOf(r, g, b)) / 255.0
                    if (luma >= 250) clippedHighlights++
                    if (luma <= 5) crushedShadows++
                    count++
                }
            }
        } finally {
            if (sample !== source && !sample.isRecycled) sample.recycle()
        }
        if (count == 0) {
            return Decision(0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f, emptyMap())
        }

        fun percentile(fraction: Float): Float {
            val target = (count * fraction).toInt().coerceIn(0, count - 1)
            var accumulated = 0
            for (i in histogram.indices) {
                accumulated += histogram[i]
                if (accumulated > target) return i / 255f
            }
            return 1f
        }

        val p10 = percentile(0.10f)
        val p25 = percentile(0.25f)
        val p50 = percentile(0.50f)
        val p75 = percentile(0.75f)
        val p90 = percentile(0.90f)
        val meanLuma = histogram.indices.sumOf { it.toDouble() * histogram[it] } / (count * 255.0)
        val averageChroma = (chroma / count).toFloat()
        val rMean = (red / count / 255.0).toFloat()
        val gMean = (green / count / 255.0).toFloat()
        val bMean = (blue / count / 255.0).toFloat()
        val highlightClip = clippedHighlights.toFloat() / count
        val shadowClip = crushedShadows.toFloat() / count
        val spread = (p90 - p10).coerceIn(0f, 1f)

        // Exposure follows median first; mean contributes only a small correction.
        var exposureEv = ((0.46f - p50) * 0.62f + (0.46f - meanLuma.toFloat()) * 0.12f)
            .coerceIn(-0.28f, 0.28f)
        if (p90 > 0.94f || highlightClip > 0.008f) exposureEv = minOf(exposureEv, 0.045f)
        if (shadowClip > 0.14f) exposureEv = minOf(exposureEv, 0.015f)

        val brightnessEv = ((0.47f - meanLuma.toFloat()) * 0.10f).coerceIn(-0.035f, 0.035f)
        val contrastScale = when {
            spread < 0.30f -> 1.035f
            spread < 0.40f -> 1.018f
            spread > 0.82f -> 0.975f
            spread > 0.72f -> 0.988f
            else -> 1f
        }
        val saturationScale = when {
            averageChroma < 0.09f -> 1.045f
            averageChroma < 0.15f -> 1.025f
            averageChroma > 0.42f -> 0.955f
            averageChroma > 0.34f -> 0.975f
            else -> 1f
        }
        val ambienceContrast = when {
            spread < 0.36f -> 1.018f
            spread > 0.78f -> 0.988f
            else -> 1f
        }
        val shadowLift = if (p25 < 0.20f && shadowClip < 0.12f) {
            ((0.20f - p25) * 0.045f).coerceIn(0f, 0.009f)
        } else 0f
        val highlightCompression = if (p75 > 0.68f || highlightClip > 0.003f) {
            (0.006f + (p90 - 0.68f).coerceIn(0f, 0.25f) * 0.035f +
                highlightClip * 0.025f).coerceIn(0f, 0.018f)
        } else 0f

        // Positive warmth means a small warm bias; neutralize only clear channel imbalance.
        val channelMean = (rMean + gMean + bMean) / 3f
        val warmthBias = ((bMean - rMean) * 0.0009f).coerceIn(-0.00022f, 0.00022f)

        // Snapseed-like parameter readout, normalized to a familiar -100..+100 scale.
        val parameters = mapOf(
            "Brightness" to (brightnessEv / 0.035f * 12f).coerceIn(-12f, 12f),
            "Contrast" to ((contrastScale - 1f) * 100f).coerceIn(-5f, 5f),
            "Saturation" to ((saturationScale - 1f) * 100f).coerceIn(-5f, 5f),
            "Ambiance" to ((ambienceContrast - 1f) * 100f).coerceIn(-3f, 3f),
            "Highlights" to (-highlightCompression * 1000f).coerceIn(-18f, 0f),
            "Shadows" to (shadowLift * 1000f).coerceIn(0f, 9f),
            "Warmth" to (warmthBias * 10000f).coerceIn(-2.2f, 2.2f)
        )
        return Decision(
            exposureEv = exposureEv,
            brightnessEv = brightnessEv,
            contrastScale = contrastScale,
            saturationScale = saturationScale,
            ambienceContrast = ambienceContrast,
            shadowLift = shadowLift,
            highlightCompression = highlightCompression,
            warmthBias = warmthBias,
            parameters = parameters
        )
    }
}
