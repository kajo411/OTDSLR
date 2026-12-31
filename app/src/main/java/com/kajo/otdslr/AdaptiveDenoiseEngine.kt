package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Adaptive local denoising for OTDSLR.
 *
 * This is a deterministic image-processing implementation, not a trained
 * generative model. It uses a regional noise map, edge-aware luma filtering,
 * stronger chroma cleanup and detail-dependent protection to avoid globally
 * smoothing clean or textured parts of a photograph.
 */
object AdaptiveDenoiseEngine {
    private const val ANALYSIS_MAX_SIDE = 512
    private const val ANALYSIS_TILE = 16

    data class Settings(
        val strength: Float = 1f,
        val detailRecovery: Float = 0.72f,
        val chromaStrength: Float = 1f
    ) {
        fun normalized() = copy(
            strength = strength.coerceIn(0f, 1f),
            detailRecovery = detailRecovery.coerceIn(0f, 1f),
            chromaStrength = chromaStrength.coerceIn(0f, 1f)
        )
    }

    data class Report(
        val noiseEstimate: Float,
        val luminanceStrength: Float,
        val chromaStrength: Float,
        val edgeProtection: Float,
        val highNoiseRegionRatio: Float = 0f,
        val detailRecovery: Float = 0.72f,
        val analyzedRegions: Int = 0,
        val engineName: String = "AdaptiveDenoiseEngine"
    )

    data class Result(val bitmap: Bitmap, val report: Report)

    fun process(
        source: Bitmap,
        strength: Float = 1f,
        detailRecovery: Float = 0.72f,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result = process(
        source,
        Settings(strength = strength, detailRecovery = detailRecovery),
        onProgress
    )

    fun process(
        source: Bitmap,
        settings: Settings,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result {
        require(!source.isRecycled) { "Source bitmap has been recycled" }
        val config = settings.normalized()
        val width = source.width
        val height = source.height
        if (width < 3 || height < 3 || config.strength <= 0f) {
            return Result(
                source.copy(Bitmap.Config.ARGB_8888, false),
                Report(0f, 0f, 0f, 1f, detailRecovery = config.detailRecovery)
            )
        }

        onProgress(0.16f, "Mapping regional image noise")
        val noiseMap = buildNoiseMap(source)
        val averageNoise = noiseMap.values.average().toFloat()
        val highNoiseRegions = noiseMap.values.count { it >= 5.5f }
        val highNoiseRatio = highNoiseRegions.toFloat() / noiseMap.values.size.coerceAtLeast(1)
        val globalNoiseAmount = noiseAmount(averageNoise)

        // A shared range LUT keeps the hot pixel loop inexpensive. Local map
        // values control the amount of filtering independently per region.
        val rangeSigma = 10f + averageNoise * 2.2f
        val rangeWeights = FloatArray(256) { difference ->
            exp(-difference.toFloat() / rangeSigma)
        }
        val spatialWeights = floatArrayOf(
            0.3679f, 0.6065f, 0.3679f,
            0.6065f, 1f, 0.6065f,
            0.3679f, 0.6065f, 0.3679f
        )

        onProgress(0.22f, "Preserving texture and cleaning color noise")
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val previous = IntArray(width)
        val current = IntArray(width)
        val next = IntArray(width)
        val out = IntArray(width)
        var measuredLumaMix = 0.0
        var measuredChromaMix = 0.0

        for (y in 0 until height) {
            val topY = max(0, y - 1)
            val bottomY = min(height - 1, y + 1)
            source.getPixels(previous, 0, width, 0, topY, width, 1)
            source.getPixels(current, 0, width, 0, y, width, 1)
            source.getPixels(next, 0, width, 0, bottomY, width, 1)

            for (x in 0 until width) {
                val center = current[x]
                val centerRgb = toYcbcr(center)
                val centerY = centerRgb[0]
                val centerCb = centerRgb[1]
                val centerCr = centerRgb[2]

                var sumWeight = 0f
                var sumY = 0f
                var sumCb = 0f
                var sumCr = 0f
                var slot = 0

                for (dy in -1..1) {
                    val row = when (dy) {
                        -1 -> previous
                        0 -> current
                        else -> next
                    }
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, width - 1)
                        val neighbor = toYcbcr(row[nx])
                        val difference = abs(neighbor[0] - centerY)
                            .roundToInt().coerceIn(0, 255)
                        val weight = spatialWeights[slot++] * rangeWeights[difference]
                        sumWeight += weight
                        sumY += neighbor[0] * weight
                        sumCb += neighbor[1] * weight
                        sumCr += neighbor[2] * weight
                    }
                }

                val safeWeight = max(sumWeight, 0.0001f)
                val filteredY = sumY / safeWeight
                val filteredCb = sumCb / safeWeight
                val filteredCr = sumCr / safeWeight

                val leftY = luma(current[(x - 1).coerceAtLeast(0)])
                val rightY = luma(current[(x + 1).coerceAtMost(width - 1)])
                val upY = luma(previous[x])
                val downY = luma(next[x])
                val maxGradient = max(
                    max(abs(leftY - centerY), abs(rightY - centerY)),
                    max(abs(upY - centerY), abs(downY - centerY))
                )
                val localLaplacian = abs(
                    4f * centerY - leftY - rightY - upY - downY
                ) * 0.25f
                val textureConfidence = (
                    (maxGradient - 3f) / 38f +
                        (localLaplacian - 1.5f) / 28f
                    ).coerceIn(0f, 1f)

                val regionalNoise = sampleNoiseMap(
                    noiseMap, x, y, width, height
                )
                val regionalAmount = noiseAmount(regionalNoise)
                val lumaMix = (
                    (0.035f + regionalAmount * 0.59f) *
                        config.strength *
                        (1f - config.detailRecovery * textureConfidence * 0.86f)
                    ).coerceIn(0f, 0.68f)
                val chromaMix = (
                    (0.08f + regionalAmount * 0.78f) *
                        config.strength *
                        config.chromaStrength *
                        (1f - textureConfidence * 0.30f)
                    ).coerceIn(0f, 0.88f)

                val outY = centerY + (filteredY - centerY) * lumaMix
                val outCb = centerCb + (filteredCb - centerCb) * chromaMix
                val outCr = centerCr + (filteredCr - centerCr) * chromaMix
                out[x] = fromYcbcr(Color.alpha(center), outY, outCb, outCr)
                measuredLumaMix += lumaMix
                measuredChromaMix += chromaMix
            }

            output.setPixels(out, 0, width, 0, y, width, 1)
            if (y % 24 == 0) {
                onProgress(
                    0.22f + 0.72f * (y.toFloat() / height),
                    "Denoising image while recovering detail"
                )
            }
        }

        val pixelCount = (width.toLong() * height.toLong()).toDouble().coerceAtLeast(1.0)
        val report = Report(
            noiseEstimate = averageNoise,
            luminanceStrength = (measuredLumaMix / pixelCount).toFloat(),
            chromaStrength = (measuredChromaMix / pixelCount).toFloat(),
            edgeProtection = 1f - config.detailRecovery * 0.86f,
            highNoiseRegionRatio = highNoiseRatio,
            detailRecovery = config.detailRecovery,
            analyzedRegions = noiseMap.values.size
        )
        onProgress(1f, "Adaptive denoise complete")
        return Result(output, report)
    }

    private data class NoiseMap(
        val values: FloatArray,
        val columns: Int,
        val rows: Int
    )

    private fun buildNoiseMap(source: Bitmap): NoiseMap {
        val scale = min(
            1f,
            ANALYSIS_MAX_SIDE.toFloat() / max(source.width, source.height)
        )
        val sample = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else source

        try {
            val columns = (sample.width + ANALYSIS_TILE - 1) / ANALYSIS_TILE
            val rows = (sample.height + ANALYSIS_TILE - 1) / ANALYSIS_TILE
            val values = FloatArray(columns * rows)
            val pixels = IntArray(sample.width * sample.height)
            sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)

            for (tileY in 0 until rows) {
                for (tileX in 0 until columns) {
                    val startX = tileX * ANALYSIS_TILE
                    val startY = tileY * ANALYSIS_TILE
                    val endX = min(sample.width - 1, startX + ANALYSIS_TILE - 1)
                    val endY = min(sample.height - 1, startY + ANALYSIS_TILE - 1)
                    val residuals = FloatArray(64)
                    var count = 0

                    var y = max(1, startY)
                    while (y < endY && count < residuals.size) {
                        var x = max(1, startX)
                        while (x < endX && count < residuals.size) {
                            val center = luma(pixels[y * sample.width + x])
                            val left = luma(pixels[y * sample.width + x - 1])
                            val right = luma(pixels[y * sample.width + x + 1])
                            val up = luma(pixels[(y - 1) * sample.width + x])
                            val down = luma(pixels[(y + 1) * sample.width + x])
                            val gradient = (abs(left - right) + abs(up - down)) * 0.5f
                            if (gradient < 24f) {
                                residuals[count++] = abs(
                                    4f * center - left - right - up - down
                                ) * 0.25f
                            }
                            x += 2
                        }
                        y += 2
                    }

                    values[tileY * columns + tileX] =
                        if (count < 4) 1.2f else {
                            residuals.sort(0, count)
                            residuals[count / 2] * 1.4826f
                        }
                }
            }
            return NoiseMap(values, columns, rows)
        } finally {
            if (sample !== source && !sample.isRecycled) sample.recycle()
        }
    }

    private fun sampleNoiseMap(
        map: NoiseMap,
        x: Int,
        y: Int,
        imageWidth: Int,
        imageHeight: Int
    ): Float {
        val mapX = ((x.toFloat() / imageWidth) * map.columns - 0.5f)
            .coerceIn(0f, (map.columns - 1).toFloat())
        val mapY = ((y.toFloat() / imageHeight) * map.rows - 0.5f)
            .coerceIn(0f, (map.rows - 1).toFloat())
        val x0 = mapX.toInt()
        val y0 = mapY.toInt()
        val x1 = min(map.columns - 1, x0 + 1)
        val y1 = min(map.rows - 1, y0 + 1)
        val fx = mapX - x0
        val fy = mapY - y0
        val top = map.values[y0 * map.columns + x0] * (1f - fx) +
            map.values[y0 * map.columns + x1] * fx
        val bottom = map.values[y1 * map.columns + x0] * (1f - fx) +
            map.values[y1 * map.columns + x1] * fx
        return top * (1f - fy) + bottom * fy
    }

    private fun noiseAmount(noise: Float): Float =
        ((noise - 1.2f) / 8.5f).coerceIn(0f, 1f)

    private fun toYcbcr(color: Int): FloatArray {
        val r = Color.red(color).toFloat()
        val g = Color.green(color).toFloat()
        val b = Color.blue(color).toFloat()
        return floatArrayOf(
            0.299f * r + 0.587f * g + 0.114f * b,
            128f - 0.168736f * r - 0.331264f * g + 0.5f * b,
            128f + 0.5f * r - 0.418688f * g - 0.081312f * b
        )
    }

    private fun fromYcbcr(alpha: Int, y: Float, cb: Float, cr: Float): Int {
        val r = (y + 1.402f * (cr - 128f)).roundToInt().coerceIn(0, 255)
        val g = (y - 0.344136f * (cb - 128f) - 0.714136f * (cr - 128f))
            .roundToInt().coerceIn(0, 255)
        val b = (y + 1.772f * (cb - 128f)).roundToInt().coerceIn(0, 255)
        return Color.argb(alpha, r, g, b)
    }

    private fun luma(color: Int): Float =
        0.299f * Color.red(color) + 0.587f * Color.green(color) +
            0.114f * Color.blue(color)
}
