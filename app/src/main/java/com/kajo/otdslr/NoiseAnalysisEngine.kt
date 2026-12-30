package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lightweight on-device noise estimator.
 *
 * It estimates sensor/compression-like variation from high-frequency residuals
 * in locally smooth patches. Edges and textured patches are excluded so they
 * are less likely to be mistaken for noise. This is an analysis stage, not a
 * denoiser and not a trained neural network.
 */
internal object NoiseAnalysisEngine {
    enum class Level { LOW, MODERATE, HIGH, UNCERTAIN }

    data class Assessment(
        val luminanceNoise: Float,
        val chromaNoise: Float,
        val flatPatchRatio: Float,
        val confidence: Float,
        val level: Level,
        /** 8x8 coarse regional noise estimates, normalized to 0..1. */
        val regionalNoiseMap: List<Float>,
        val recommendation: String
    )

    fun analyze(source: Bitmap): Assessment {
        val maxSide = 256
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val sample = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else source

        try {
            if (sample.width < 3 || sample.height < 3) return uncertain()

            val width = sample.width
            val height = sample.height
            val pixels = IntArray(width * height)
            sample.getPixels(pixels, 0, width, 0, 0, width, height)

            val luma = FloatArray(pixels.size)
            val red = FloatArray(pixels.size)
            val green = FloatArray(pixels.size)
            val blue = FloatArray(pixels.size)
            for (i in pixels.indices) {
                val pixel = pixels[i]
                red[i] = Color.red(pixel) / 255f
                green[i] = Color.green(pixel) / 255f
                blue[i] = Color.blue(pixel) / 255f
                luma[i] = 0.2126f * red[i] + 0.7152f * green[i] + 0.0722f * blue[i]
            }

            val lumaResiduals = FloatArray(pixels.size)
            val chromaResiduals = FloatArray(pixels.size)
            val regionSums = FloatArray(64)
            val regionCounts = IntArray(64)
            var accepted = 0
            var candidates = 0

            for (y in 1 until height - 1) {
                for (x in 1 until width - 1) {
                    val i = y * width + x
                    val left = i - 1
                    val right = i + 1
                    val up = i - width
                    val down = i + width

                    val localMin = minOf(luma[i], luma[left], luma[right], luma[up], luma[down])
                    val localMax = maxOf(luma[i], luma[left], luma[right], luma[up], luma[down])
                    val gradient = abs(luma[left] - luma[right]) +
                        abs(luma[up] - luma[down])
                    candidates++

                    // Reject edges and high-frequency texture before estimating noise.
                    if (localMax - localMin > 0.075f || gradient > 0.065f) continue

                    val neighborLuma = (luma[left] + luma[right] + luma[up] + luma[down]) * 0.25f
                    val lumaResidual = abs(luma[i] - neighborLuma)

                    val centerRG = red[i] - green[i]
                    val centerBG = blue[i] - green[i]
                    val neighborRG = ((red[left] - green[left]) +
                        (red[right] - green[right]) +
                        (red[up] - green[up]) +
                        (red[down] - green[down])) * 0.25f
                    val neighborBG = ((blue[left] - green[left]) +
                        (blue[right] - green[right]) +
                        (blue[up] - green[up]) +
                        (blue[down] - green[down])) * 0.25f
                    val chromaResidual = (abs(centerRG - neighborRG) +
                        abs(centerBG - neighborBG)) * 0.5f

                    lumaResiduals[accepted] = lumaResidual
                    chromaResiduals[accepted] = chromaResidual
                    val regionX = (x * 8 / width).coerceIn(0, 7)
                    val regionY = (y * 8 / height).coerceIn(0, 7)
                    val region = regionY * 8 + regionX
                    regionSums[region] += lumaResidual
                    regionCounts[region]++
                    accepted++
                }
            }

            val flatRatio = accepted.toFloat() / candidates.coerceAtLeast(1)
            if (accepted < 32) {
                return Assessment(
                    luminanceNoise = 0f,
                    chromaNoise = 0f,
                    flatPatchRatio = flatRatio,
                    confidence = (accepted / 32f).coerceIn(0f, 0.35f),
                    level = Level.UNCERTAIN,
                    regionalNoiseMap = List(64) { 0f },
                    recommendation = "Noise estimate is uncertain; preserve texture and use conservative denoising."
                )
            }

            val lumaMedian = median(lumaResiduals, accepted)
            val chromaMedian = median(chromaResiduals, accepted)
            // Center-minus-four-neighbor residual has sqrt(1.25) noise gain.
            val lumaSigma = (lumaMedian / (0.6745f * sqrt(1.25f))).coerceIn(0f, 0.12f)
            val chromaSigma = (chromaMedian / (0.6745f * sqrt(1.25f))).coerceIn(0f, 0.16f)

            val confidence = (
                (accepted / 320f).coerceAtMost(1f) *
                    (0.45f + flatRatio.coerceIn(0f, 1f) * 0.55f)
                ).coerceIn(0.15f, 1f)

            val level = when {
                confidence < 0.28f -> Level.UNCERTAIN
                lumaSigma >= 0.030f || chromaSigma >= 0.036f -> Level.HIGH
                lumaSigma >= 0.014f || chromaSigma >= 0.018f -> Level.MODERATE
                else -> Level.LOW
            }

            val recommendation = when (level) {
                Level.HIGH ->
                    "Strong adaptive denoising is justified; prioritize chroma cleanup and protect edges and fine texture."
                Level.MODERATE ->
                    "Use moderate luminance and chroma denoising with edge-aware texture protection."
                Level.LOW ->
                    "Use light chroma cleanup only; preserve natural grain and fine detail."
                Level.UNCERTAIN ->
                    "Use conservative denoising because the image has too few reliable flat patches."
            }

            val regionalMap = List(64) { region ->
                if (regionCounts[region] < 4) 0f
                else (regionSums[region] / regionCounts[region] / 0.06f).coerceIn(0f, 1f)
            }

            return Assessment(
                luminanceNoise = lumaSigma,
                chromaNoise = chromaSigma,
                flatPatchRatio = flatRatio,
                confidence = confidence,
                level = level,
                regionalNoiseMap = regionalMap,
                recommendation = recommendation
            )
        } finally {
            if (sample !== source && !sample.isRecycled) sample.recycle()
        }
    }

    private fun median(values: FloatArray, count: Int): Float {
        val sorted = values.copyOf(count)
        sorted.sort()
        val middle = count / 2
        return if (count % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) * 0.5f
        } else sorted[middle]
    }

    private fun uncertain() = Assessment(
        luminanceNoise = 0f,
        chromaNoise = 0f,
        flatPatchRatio = 0f,
        confidence = 0f,
        level = Level.UNCERTAIN,
        regionalNoiseMap = List(64) { 0f },
        recommendation = "Noise estimate is unavailable; preserve texture and use conservative denoising."
    )
}
