package com.kajo.otdslr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Fully automatic, depth-aware background rendering.
 *
 * MiDaS supplies a monocular inverse-depth estimate. We select a conservative
 * focus plane from the central subject region, then blend progressively
 * stronger low-resolution blur layers only behind that plane. The original
 * full-resolution pixels remain the sharp source, preserving foreground detail.
 */
internal object NaturalBokehEngine {
    private const val MAX_RENDER_SIDE = 1600
    private const val MIN_DEPTH_SPREAD = 0.12f

    data class Report(
        val applied: Boolean,
        val focusDepth: Float = 0f,
        val depthSpread: Float = 0f,
        val reason: String
    )

    data class Output(val bitmap: Bitmap, val report: Report)

    suspend fun process(context: Context, source: Bitmap): Output? {
        if (source.isRecycled || source.width < 96 || source.height < 96) return null
        val depth = NeuralDepthEstimator.estimate(context.applicationContext, source)
            ?: return null
        return withContext(Dispatchers.Default) {
            if (source.isRecycled) return@withContext null
            render(source, depth)
        }
    }

    private fun render(source: Bitmap, depth: NeuralDepthEstimator.DepthMap): Output? {
        val values = depth.values
        if (depth.width < 8 || depth.height < 8 ||
            values.size != depth.width * depth.height ||
            values.any { !it.isFinite() }
        ) return null

        val sorted = values.copyOf().also { it.sort() }
        val p10 = percentile(sorted, 0.10f)
        val p35 = percentile(sorted, 0.35f)
        val p90 = percentile(sorted, 0.90f)
        val spread = p90 - p10
        if (spread < MIN_DEPTH_SPREAD) return null

        // Center-weighted focus selection avoids focusing on distant background.
        val center = ArrayList<Float>(depth.width * depth.height / 3)
        for (y in depth.height / 5 until depth.height * 4 / 5) {
            for (x in depth.width / 5 until depth.width * 4 / 5) {
                center += values[y * depth.width + x]
            }
        }
        if (center.isEmpty()) return null
        center.sort()
        val focus = percentile(center.toFloatArray(), 0.68f)
        val separation = focus - p35
        if (separation < 0.075f || focus < p35) return null

        val scale = minOf(1f, MAX_RENDER_SIDE.toFloat() / maxOf(source.width, source.height))
        val smallWidth = (source.width * scale).roundToInt().coerceAtLeast(1)
        val smallHeight = (source.height * scale).roundToInt().coerceAtLeast(1)
        val small = if (smallWidth == source.width && smallHeight == source.height) {
            source
        } else {
            Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
        }

        var blur4: Bitmap? = null
        var blur9: Bitmap? = null
        var blur16: Bitmap? = null
        try {
            blur4 = boxBlur(small, 4)
            blur9 = boxBlur(small, 9)
            blur16 = boxBlur(small, 16)

            val width = source.width
            val height = source.height
            val smallCount = smallWidth * smallHeight
            val pixels4 = IntArray(smallCount)
            val pixels9 = IntArray(smallCount)
            val pixels16 = IntArray(smallCount)
            blur4.getPixels(pixels4, 0, smallWidth, 0, 0, smallWidth, smallHeight)
            blur9.getPixels(pixels9, 0, smallWidth, 0, 0, smallWidth, smallHeight)
            blur16.getPixels(pixels16, 0, smallWidth, 0, 0, smallWidth, smallHeight)

            val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val sourceRow = IntArray(width)
            val outputRow = IntArray(width)
            val overallStrength = ((spread - MIN_DEPTH_SPREAD) / 0.34f)
                .coerceIn(0.25f, 0.78f)

            for (y in 0 until height) {
                source.getPixels(sourceRow, 0, width, 0, y, width, 1)
                val depthY = y.toFloat() / (height - 1).coerceAtLeast(1) * (depth.height - 1)
                val blurY = (y.toFloat() * smallHeight / height)
                    .toInt().coerceIn(0, smallHeight - 1)
                for (x in 0 until width) {
                    val depthX = x.toFloat() / (width - 1).coerceAtLeast(1) * (depth.width - 1)
                    val d = sampleDepth(values, depth.width, depth.height, depthX, depthY)

                    // Only defocus areas clearly behind the chosen focus plane.
                    val behind = focus - d
                    val amount = smoothstep(0.055f, 0.40f, behind) * overallStrength
                    if (amount < 0.012f) {
                        outputRow[x] = sourceRow[x]
                        continue
                    }

                    val blurX = (x.toFloat() * smallWidth / width)
                        .toInt().coerceIn(0, smallWidth - 1)
                    val index = blurY * smallWidth + blurX
                    val level = (amount / overallStrength * 3f).coerceIn(0f, 3f)
                    val blurred = when {
                        level < 1f -> mix(pixels4[index], pixels9[index], level)
                        level < 2f -> mix(pixels9[index], pixels16[index], level - 1f)
                        else -> pixels16[index]
                    }
                    outputRow[x] = mix(sourceRow[x], blurred, amount)
                }
                output.setPixels(outputRow, 0, width, 0, y, width, 1)
            }

            return Output(
                output,
                Report(
                    applied = true,
                    focusDepth = focus,
                    depthSpread = spread,
                    reason = "Depth-aware natural background separation"
                )
            )
        } catch (_: OutOfMemoryError) {
            return null
        } finally {
            blur4?.takeIf { !it.isRecycled }?.recycle()
            blur9?.takeIf { !it.isRecycled }?.recycle()
            blur16?.takeIf { !it.isRecycled }?.recycle()
            if (small !== source && !small.isRecycled) small.recycle()
        }
    }

    private fun boxBlur(source: Bitmap, radius: Int): Bitmap {
        val width = source.width
        val height = source.height
        val count = width * height
        val input = IntArray(count)
        val horizontal = IntArray(count)
        val output = IntArray(count)
        source.getPixels(input, 0, width, 0, 0, width, height)
        val window = radius * 2 + 1

        for (y in 0 until height) {
            var a = 0; var r = 0; var g = 0; var b = 0
            for (k in -radius..radius) {
                val p = input[y * width + k.coerceIn(0, width - 1)]
                a += p ushr 24; r += p ushr 16 and 255
                g += p ushr 8 and 255; b += p and 255
            }
            for (x in 0 until width) {
                horizontal[y * width + x] = (a / window shl 24) or
                    (r / window shl 16) or (g / window shl 8) or (b / window)
                val remove = input[y * width + (x - radius).coerceIn(0, width - 1)]
                val add = input[y * width + (x + radius + 1).coerceIn(0, width - 1)]
                a += (add ushr 24) - (remove ushr 24)
                r += (add ushr 16 and 255) - (remove ushr 16 and 255)
                g += (add ushr 8 and 255) - (remove ushr 8 and 255)
                b += (add and 255) - (remove and 255)
            }
        }

        for (x in 0 until width) {
            var a = 0; var r = 0; var g = 0; var b = 0
            for (k in -radius..radius) {
                val p = horizontal[k.coerceIn(0, height - 1) * width + x]
                a += p ushr 24; r += p ushr 16 and 255
                g += p ushr 8 and 255; b += p and 255
            }
            for (y in 0 until height) {
                output[y * width + x] = (a / window shl 24) or
                    (r / window shl 16) or (g / window shl 8) or (b / window)
                val remove = horizontal[(y - radius).coerceIn(0, height - 1) * width + x]
                val add = horizontal[(y + radius + 1).coerceIn(0, height - 1) * width + x]
                a += (add ushr 24) - (remove ushr 24)
                r += (add ushr 16 and 255) - (remove ushr 16 and 255)
                g += (add ushr 8 and 255) - (remove ushr 8 and 255)
                b += (add and 255) - (remove and 255)
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(output, 0, width, 0, 0, width, height)
        }
    }

    private fun sampleDepth(data: FloatArray, width: Int, height: Int, x: Float, y: Float): Float {
        val x0 = floor(x).toInt().coerceIn(0, width - 1)
        val y0 = floor(y).toInt().coerceIn(0, height - 1)
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val fx = (x - x0).coerceIn(0f, 1f)
        val fy = (y - y0).coerceIn(0f, 1f)
        val top = data[y0 * width + x0] * (1f - fx) + data[y0 * width + x1] * fx
        val bottom = data[y1 * width + x0] * (1f - fx) + data[y1 * width + x1] * fx
        return top * (1f - fy) + bottom * fy
    }

    private fun percentile(sorted: FloatArray, p: Float): Float {
        if (sorted.isEmpty()) return 0f
        return sorted[((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)]
    }

    private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun mix(a: Int, b: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        val inv = 1f - t
        val alpha = (Color.alpha(a) * inv + Color.alpha(b) * t).roundToInt()
        val red = (Color.red(a) * inv + Color.red(b) * t).roundToInt()
        val green = (Color.green(a) * inv + Color.green(b) * t).roundToInt()
        val blue = (Color.blue(a) * inv + Color.blue(b) * t).roundToInt()
        return Color.argb(alpha, red, green, blue)
    }
}
