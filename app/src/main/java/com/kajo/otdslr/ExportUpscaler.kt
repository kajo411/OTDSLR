package com.kajo.otdslr

import android.graphics.Bitmap
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Memory-conscious, separable Catmull-Rom bicubic upscaler.
 *
 * It only enlarges images below the target pixel count. Images already at or
 * above the target retain their native dimensions and are never downscaled.
 * The filter improves interpolation smoothness; it does not invent recovered
 * optical detail.
 */
object ExportUpscaler {
    private const val TARGET_PIXELS = 16_000_000L
    private const val MIN_SCALE = 1.0001

    fun upscaleTo16Mp(source: Bitmap, onProgress: ((Float) -> Unit)? = null): Bitmap {
        require(!source.isRecycled) { "Cannot upscale a recycled bitmap." }
        val sourcePixels = source.width.toLong() * source.height.toLong()
        if (sourcePixels >= TARGET_PIXELS) return source

        val scale = sqrt(TARGET_PIXELS.toDouble() / sourcePixels.toDouble())
        if (scale < MIN_SCALE) return source

        val outWidth = (source.width * scale).toInt().coerceAtLeast(source.width)
        val outHeight = (source.height * scale).toInt().coerceAtLeast(source.height)
        val output = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)

        val xBase = IntArray(outWidth)
        val xWeights = Array(outWidth) { FloatArray(4) }
        for (x in 0 until outWidth) {
            val position = ((x + 0.5f) * source.width / outWidth) - 0.5f
            val base = floor(position).toInt()
            xBase[x] = base
            val t = position - base
            xWeights[x][0] = cubicWeight(1f + t)
            xWeights[x][1] = cubicWeight(t)
            xWeights[x][2] = cubicWeight(1f - t)
            xWeights[x][3] = cubicWeight(2f - t)
        }

        val sourceRow = IntArray(source.width)
        val horizontalRows = Array(4) { IntArray(outWidth) }
        val outputRow = IntArray(outWidth)
        val yWeights = FloatArray(4)

        try {
            for (y in 0 until outHeight) {
                val position = ((y + 0.5f) * source.height / outHeight) - 0.5f
                val base = floor(position).toInt()
                val t = position - base
                yWeights[0] = cubicWeight(1f + t)
                yWeights[1] = cubicWeight(t)
                yWeights[2] = cubicWeight(1f - t)
                yWeights[3] = cubicWeight(2f - t)

                for (ky in 0..3) {
                    val sy = (base + ky - 1).coerceIn(0, source.height - 1)
                    source.getPixels(sourceRow, 0, source.width, 0, sy, source.width, 1)
                    val horizontal = horizontalRows[ky]
                    for (x in 0 until outWidth) {
                        val sx = xBase[x]
                        val weights = xWeights[x]
                        val p0 = sourceRow[(sx - 1).coerceIn(0, source.width - 1)]
                        val p1 = sourceRow[sx.coerceIn(0, source.width - 1)]
                        val p2 = sourceRow[(sx + 1).coerceIn(0, source.width - 1)]
                        val p3 = sourceRow[(sx + 2).coerceIn(0, source.width - 1)]
                        val a = channel(p0, 24, weights, p1, p2, p3)
                        val r = channel(p0, 16, weights, p1, p2, p3)
                        val g = channel(p0, 8, weights, p1, p2, p3)
                        val b = channel(p0, 0, weights, p1, p2, p3)
                        horizontal[x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }

                for (x in 0 until outWidth) {
                    var a = 0f
                    var r = 0f
                    var g = 0f
                    var b = 0f
                    for (ky in 0..3) {
                        val pixel = horizontalRows[ky][x]
                        val weight = yWeights[ky]
                        a += ((pixel ushr 24) and 255) * weight
                        r += ((pixel ushr 16) and 255) * weight
                        g += ((pixel ushr 8) and 255) * weight
                        b += (pixel and 255) * weight
                    }
                    outputRow[x] = (clamp(a) shl 24) or (clamp(r) shl 16) or
                        (clamp(g) shl 8) or clamp(b)
                }
                output.setPixels(outputRow, 0, outWidth, 0, y, outWidth, 1)
                if (y % 96 == 0 || y == outHeight - 1) {
                    onProgress?.invoke((y + 1).toFloat() / outHeight)
                }
            }
            return output
        } catch (error: Throwable) {
            if (!output.isRecycled) output.recycle()
            throw error
        }
    }

    private fun cubicWeight(value: Float): Float {
        val x = kotlin.math.abs(value)
        return when {
            x < 1f -> 1.5f * x * x * x - 2.5f * x * x + 1f
            x < 2f -> -0.5f * x * x * x + 2.5f * x * x - 4f * x + 2f
            else -> 0f
        }
    }

    private fun channel(
        p0: Int,
        shift: Int,
        weights: FloatArray,
        p1: Int = p0,
        p2: Int = p0,
        p3: Int = p0
    ): Int {
        val value = ((p0 ushr shift) and 255) * weights[0] +
            ((p1 ushr shift) and 255) * weights[1] +
            ((p2 ushr shift) and 255) * weights[2] +
            ((p3 ushr shift) and 255) * weights[3]
        return clamp(value)
    }

    private fun clamp(value: Float): Int = value.toInt().coerceIn(0, 255)
}
