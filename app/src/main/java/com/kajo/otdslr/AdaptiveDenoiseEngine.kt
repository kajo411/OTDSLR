package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OTDSLR Adaptive Denoise: a lightweight, fully local, edge-aware RGB denoiser.
 *
 * It estimates noise from low-gradient regions, then performs a small bilateral
 * neighbourhood pass in luma/chroma space. Chroma is cleaned more strongly than
 * luma; range weights protect edges and a detail gate protects fine texture.
 * This is a classical image-processing algorithm, not a learned AI model.
 */
object AdaptiveDenoiseEngine {
    data class Report(
        val noiseEstimate: Float,
        val luminanceStrength: Float,
        val chromaStrength: Float,
        val edgeProtection: Float
    )

    data class Result(val bitmap: Bitmap, val report: Report)

    fun process(
        source: Bitmap,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result {
        require(!source.isRecycled) { "Source bitmap has been recycled" }
        val width = source.width
        val height = source.height
        if (width < 3 || height < 3) {
            return Result(source.copy(Bitmap.Config.ARGB_8888, false),
                Report(0f, 0f, 0f, 1f))
        }

        onProgress(0.19f, "Analyzing image noise")
        val noise = estimateNoise(source)
        // Noise score is normalized to 0..1. Keep clean photos almost untouched.
        val noiseAmount = ((noise - 1.35f) / 10.5f).coerceIn(0f, 1f)
        val lumaStrength = (0.07f + noiseAmount * 0.38f).coerceIn(0.07f, 0.45f)
        val chromaStrength = (0.18f + noiseAmount * 0.58f).coerceIn(0.18f, 0.78f)
        val edgeProtection = 0.82f

        onProgress(0.21f, "Cleaning color noise and preserving edges")
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val previous = IntArray(width)
        val current = IntArray(width)
        val next = IntArray(width)
        val out = IntArray(width)
        val rangeWeights = FloatArray(256) { difference ->
            exp(-difference.toFloat() / (13f + noiseAmount * 17f))
        }
        val spatial = floatArrayOf(
            0.3679f, 0.6065f, 0.3679f,
            0.6065f, 1f, 0.6065f,
            0.3679f, 0.6065f, 0.3679f
        )

        for (y in 0 until height) {
            val topY = max(0, y - 1)
            val bottomY = min(height - 1, y + 1)
            source.getPixels(previous, 0, width, 0, topY, width, 1)
            source.getPixels(current, 0, width, 0, y, width, 1)
            source.getPixels(next, 0, width, 0, bottomY, width, 1)

            for (x in 0 until width) {
                val center = current[x]
                val cr = Color.red(center).toFloat()
                val cg = Color.green(center).toFloat()
                val cb = Color.blue(center).toFloat()
                val centerY = 0.299f * cr + 0.587f * cg + 0.114f * cb
                val centerCb = 128f - 0.168736f * cr - 0.331264f * cg + 0.5f * cb
                val centerCr = 128f + 0.5f * cr - 0.418688f * cg - 0.081312f * cb
                var sumWeight = 0f
                var sumY = 0f
                var sumCb = 0f
                var sumCr = 0f
                var slot = 0

                for (dy in -1..1) {
                    val row = when (dy) { -1 -> previous; 0 -> current; else -> next }
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, width - 1)
                        val pixel = row[nx]
                        val r = Color.red(pixel).toFloat()
                        val g = Color.green(pixel).toFloat()
                        val b = Color.blue(pixel).toFloat()
                        val yy = 0.299f * r + 0.587f * g + 0.114f * b
                        val cb = 128f - 0.168736f * r - 0.331264f * g + 0.5f * b
                        val cr2 = 128f + 0.5f * r - 0.418688f * g - 0.081312f * b
                        val difference = abs(yy - centerY).roundToInt().coerceIn(0, 255)
                        val weight = spatial[slot++] * rangeWeights[difference]
                        sumWeight += weight
                        sumY += yy * weight
                        sumCb += cb * weight
                        sumCr += cr2 * weight
                    }
                }

                val safeWeight = max(sumWeight, 0.0001f)
                val filteredY = sumY / safeWeight
                val filteredCb = sumCb / safeWeight
                val filteredCr = sumCr / safeWeight
                val localDifference = abs(filteredY - centerY)
                // Fine/high-contrast structures get less luminance smoothing.
                val detailGate = (1f - localDifference / 34f).coerceIn(0.12f, 1f)
                val lumaMix = lumaStrength * detailGate * edgeProtection
                val chromaMix = chromaStrength * (0.70f + detailGate * 0.30f)
                val outY = centerY + (filteredY - centerY) * lumaMix
                val outCb = centerCb + (filteredCb - centerCb) * chromaMix
                val outCr = centerCr + (filteredCr - centerCr) * chromaMix

                val r = (outY + 1.402f * (outCr - 128f)).roundToInt().coerceIn(0, 255)
                val g = (outY - 0.344136f * (outCb - 128f) - 0.714136f * (outCr - 128f))
                    .roundToInt().coerceIn(0, 255)
                val b = (outY + 1.772f * (outCb - 128f)).roundToInt().coerceIn(0, 255)
                out[x] = Color.argb(Color.alpha(center), r, g, b)
            }
            output.setPixels(out, 0, width, 0, y, width, 1)
            if (y % 32 == 0) {
                onProgress(0.21f + 0.08f * (y.toFloat() / height), "Denoising image")
            }
        }

        onProgress(0.30f, "Denoise complete")
        return Result(output, Report(noise, lumaStrength, chromaStrength, edgeProtection))
    }

    /**
     * Estimates high-frequency variation only in relatively flat patches so
     * strong real edges do not get mistaken for sensor noise.
     */
    private fun estimateNoise(bitmap: Bitmap): Float {
        val sampleW = min(160, bitmap.width)
        val sampleH = min(160, bitmap.height)
        val stepX = max(1, bitmap.width / sampleW)
        val stepY = max(1, bitmap.height / sampleH)
        var residual = 0.0
        var accepted = 0
        var visited = 0
        var y = 1
        while (y < bitmap.height - 1) {
            var x = 1
            while (x < bitmap.width - 1) {
                val c = bitmap.getPixel(x, y)
                val l = luma(c)
                val left = luma(bitmap.getPixel(x - stepX.coerceAtMost(x), y))
                val right = luma(bitmap.getPixel(min(bitmap.width - 1, x + stepX), y))
                val up = luma(bitmap.getPixel(x, y - stepY.coerceAtMost(y)))
                val down = luma(bitmap.getPixel(x, min(bitmap.height - 1, y + stepY)))
                val gradient = (abs(left - right) + abs(up - down)) * 0.5f
                val laplacian = abs(4f * l - left - right - up - down) * 0.25f
                if (gradient < 22f) {
                    residual += laplacian
                    accepted++
                }
                visited++
                x += stepX
            }
            y += stepY
        }
        if (accepted == 0 || visited == 0) return 1.35f
        return (residual / accepted).toFloat().coerceIn(0f, 24f)
    }

    private fun luma(color: Int): Float =
        0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
}
