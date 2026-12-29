package com.kajo.otdslr

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlin.math.roundToInt

/**
 * Person-aware background softening.
 *
 * This is portrait segmentation, not a general-purpose depth estimator:
 * ML Kit's selfie model is intended for people and may not detect pets or objects.
 */
object PortraitBokeh {
    fun applyInPlace(bitmap: Bitmap, strength: Float): Boolean {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        val segmenter = Segmentation.getClient(options)

        try {
            val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(bitmap, 0)))
            val maskWidth = mask.width
            val maskHeight = mask.height
            val confidence = mask.buffer
            if (maskWidth <= 0 || maskHeight <= 0 || confidence.capacity() < maskWidth * maskHeight) {
                return false
            }

            // Avoid applying blur when segmentation found no convincing person
            // or classified almost the entire frame as foreground.
            var foregroundCount = 0
            val maskPixels = maskWidth.toLong() * maskHeight.toLong()
            for (index in 0 until maskPixels.toInt()) {
                if (((confidence.get(index).toInt() and 0xff) / 255f) >= 0.5f) {
                    foregroundCount++
                }
            }
            val foregroundRatio = foregroundCount.toFloat() / maskPixels.toFloat()
            if (foregroundRatio !in 0.04f..0.92f) return false

            // Blur a reduced background copy to keep peak memory and CPU use bounded.
            val scale = minOf(1f, 1200f / maxOf(bitmap.width, bitmap.height))
            val smallWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val smallHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(bitmap, smallWidth, smallHeight, true)
            val blurred = boxBlur(small, (10f + 22f * strength.coerceIn(0f, 1f)).roundToInt())
            val backgroundPixels = IntArray(smallWidth * smallHeight)
            blurred.getPixels(backgroundPixels, 0, smallWidth, 0, 0, smallWidth, smallHeight)

            val width = bitmap.width
            val height = bitmap.height
            val foregroundRow = IntArray(width)
            val outputRow = IntArray(width)
            val blurStrength = strength.coerceIn(0f, 1f)

            for (y in 0 until height) {
                bitmap.getPixels(foregroundRow, 0, width, 0, y, width, 1)
                val maskY = (y.toLong() * maskHeight / height).toInt().coerceIn(0, maskHeight - 1)
                val bgY = (y.toFloat() * smallHeight / height).toInt().coerceIn(0, smallHeight - 1)
                for (x in 0 until width) {
                    val maskX = (x.toLong() * maskWidth / width).toInt().coerceIn(0, maskWidth - 1)
                    val raw = (confidence.get(maskY * maskWidth + maskX).toInt() and 0xff) / 255f
                    // Soft transition preserves antialiased hair and clothing boundaries.
                    val t = ((raw - 0.22f) / 0.56f).coerceIn(0f, 1f)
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

            if (blurred !== small) blurred.recycle()
            if (small !== bitmap) small.recycle()
            return true
        } finally {
            segmenter.close()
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
