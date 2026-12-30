package com.kajo.otdslr

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/**
 * Person-aware background softening.
 *
 * This is portrait segmentation, not a general-purpose depth estimator:
 * ML Kit's selfie model is intended for people and may not detect pets or objects.
 */
object PortraitBokeh {
    fun applyInPlace(bitmap: Bitmap, strength: Float): Boolean {
        if (bitmap.isRecycled || strength <= 0f) return false

        // Segment a bounded preview-sized copy; keep the original resolution for rendering.
        val segmentationScale = minOf(1f, 1024f / maxOf(bitmap.width, bitmap.height))
        val segmentationInput = if (segmentationScale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * segmentationScale).roundToInt().coerceAtLeast(1),
                (bitmap.height * segmentationScale).roundToInt().coerceAtLeast(1),
                true
            )
        } else bitmap

        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        val segmenter = Segmentation.getClient(options)
        var smallBitmap: Bitmap? = null
        var blurredBitmap: Bitmap? = null

        try {
            val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(segmentationInput, 0)))
            val maskWidth = mask.width
            val maskHeight = mask.height
            // ML Kit stores one 32-bit float confidence value per mask pixel.
            val confidence = mask.buffer.duplicate()
                .order(ByteOrder.nativeOrder())
                .apply { rewind() }
                .asFloatBuffer()
            val maskPixels = maskWidth.toLong() * maskHeight.toLong()
            if (maskWidth <= 0 || maskHeight <= 0 ||
                maskPixels <= 0L || maskPixels > Int.MAX_VALUE ||
                confidence.capacity().toLong() < maskPixels
            ) return false

            // Reject empty or implausibly broad masks rather than blur the whole frame.
            var foregroundCount = 0
            for (index in 0 until maskPixels.toInt()) {
                if (confidence.get(index).coerceIn(0f, 1f) >= 0.5f) {
                    foregroundCount++
                }
            }
            val foregroundRatio = foregroundCount.toFloat() / maskPixels.toFloat()
            if (foregroundRatio !in 0.04f..0.92f) return false

            // Blur a reduced copy to bound memory and CPU use on high-resolution originals.
            val scale = minOf(1f, 1200f / maxOf(bitmap.width, bitmap.height))
            val smallWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val smallHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(bitmap, smallWidth, smallHeight, true)
            smallBitmap = small
            val blurred = boxBlur(small, (10f + 22f * strength.coerceIn(0f, 1f)).roundToInt())
            blurredBitmap = blurred
            val backgroundPixels = IntArray(smallWidth * smallHeight)
            blurred.getPixels(backgroundPixels, 0, smallWidth, 0, 0, smallWidth, smallHeight)

            val width = bitmap.width
            val height = bitmap.height
            val foregroundRow = IntArray(width)
            val outputRow = IntArray(width)
            val blurStrength = strength.coerceIn(0f, 1f)

            for (y in 0 until height) {
                bitmap.getPixels(foregroundRow, 0, width, 0, y, width, 1)
                val maskY = y.toFloat() / (height - 1).coerceAtLeast(1) * (maskHeight - 1)
                val bgY = (y.toFloat() * smallHeight / height).toInt().coerceIn(0, smallHeight - 1)
                for (x in 0 until width) {
                    val maskX = x.toFloat() / (width - 1).coerceAtLeast(1) * (maskWidth - 1)
                    val raw = sampleConfidence(confidence, maskWidth, maskHeight, maskX, maskY)
                    // A smooth confidence ramp keeps fine hair and soft edges from looking cut out.
                    val t = ((raw - 0.18f) / 0.64f).coerceIn(0f, 1f)
                    val foreground = t * t * (3f - 2f * t)
                    val blend = (1f - foreground) * blurStrength

                    val bgX = (x.toFloat() * smallWidth / width).toInt().coerceIn(0, smallWidth - 1)
                    val fg = foregroundRow[x]
                    val bg = backgroundPixels[bgY * smallWidth + bgX]
                    val inv = 1f - blend
                    val a = (((fg ushr 24) and 0xff) * inv + ((bg ushr 24) and 0xff) * blend).roundToInt()
                    val r = (((fg ushr 16) and 0xff) * inv + ((bg ushr 16) and 0xff) * blend).roundToInt()
                    val g = (((fg ushr 8) and 0xff) * inv + ((bg ushr 8) and 0xff) * blend).roundToInt()
                    val b = ((fg and 0xff) * inv + (bg and 0xff) * blend).roundToInt()
                    outputRow[x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                bitmap.setPixels(outputRow, 0, width, 0, y, width, 1)
            }
            return true
        } finally {
            if (blurredBitmap != null && blurredBitmap !== smallBitmap && !blurredBitmap.isRecycled) {
                blurredBitmap.recycle()
            }
            if (smallBitmap != null && smallBitmap !== bitmap && !smallBitmap.isRecycled) {
                smallBitmap.recycle()
            }
            if (segmentationInput !== bitmap && !segmentationInput.isRecycled) {
                segmentationInput.recycle()
            }
            segmenter.close()
        }
    }

    private fun sampleConfidence(
        buffer: FloatBuffer,
        width: Int,
        height: Int,
        x: Float,
        y: Float
    ): Float {
        val x0 = kotlin.math.floor(x).toInt().coerceIn(0, width - 1)
        val y0 = kotlin.math.floor(y).toInt().coerceIn(0, height - 1)
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val fx = (x - x0).coerceIn(0f, 1f)
        val fy = (y - y0).coerceIn(0f, 1f)
        fun value(px: Int, py: Int) = buffer.get(py * width + px).coerceIn(0f, 1f)
        val top = value(x0, y0) * (1f - fx) + value(x1, y0) * fx
        val bottom = value(x0, y1) * (1f - fx) + value(x1, y1) * fx
        return top * (1f - fy) + bottom * fy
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
            var aa = 0
            var rr = 0
            var gg = 0
            var bb = 0
            for (k in -radius..radius) {
                val pixel = input[y * width + k.coerceIn(0, width - 1)]
                aa += pixel ushr 24
                rr += (pixel ushr 16) and 0xff
                gg += (pixel ushr 8) and 0xff
                bb += pixel and 0xff
            }
            for (x in 0 until width) {
                horizontal[y * width + x] =
                    ((aa / window) shl 24) or ((rr / window) shl 16) or
                    ((gg / window) shl 8) or (bb / window)
                val remove = input[y * width + (x - radius).coerceIn(0, width - 1)]
                val add = input[y * width + (x + radius + 1).coerceIn(0, width - 1)]
                aa += (add ushr 24) - (remove ushr 24)
                rr += ((add ushr 16) and 0xff) - ((remove ushr 16) and 0xff)
                gg += ((add ushr 8) and 0xff) - ((remove ushr 8) and 0xff)
                bb += (add and 0xff) - (remove and 0xff)
            }
        }

        for (x in 0 until width) {
            var aa = 0
            var rr = 0
            var gg = 0
            var bb = 0
            for (k in -radius..radius) {
                val pixel = horizontal[k.coerceIn(0, height - 1) * width + x]
                aa += pixel ushr 24
                rr += (pixel ushr 16) and 0xff
                gg += (pixel ushr 8) and 0xff
                bb += pixel and 0xff
            }
            for (y in 0 until height) {
                output[y * width + x] =
                    ((aa / window) shl 24) or ((rr / window) shl 16) or
                    ((gg / window) shl 8) or (bb / window)
                val remove = horizontal[(y - radius).coerceIn(0, height - 1) * width + x]
                val add = horizontal[(y + radius + 1).coerceIn(0, height - 1) * width + x]
                aa += (add ushr 24) - (remove ushr 24)
                rr += ((add ushr 16) and 0xff) - ((remove ushr 16) and 0xff)
                gg += ((add ushr 8) and 0xff) - ((remove ushr 8) and 0xff)
                bb += (add and 0xff) - (remove and 0xff)
            }
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(output, 0, width, 0, 0, width, height)
        return result
    }
}
