package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Content-adaptive export detail finishing.
 *
 * This is a deterministic on-device image-analysis heuristic, not a trained
 * neural super-resolution model. It restores restrained local edge contrast
 * after interpolation, while suppressing sharpening in smooth regions to
 * reduce noise amplification and halos. Operates in-place to avoid allocating
 * another 16MP bitmap.
 */
object ExportDetailEnhancer {
    fun enhanceInPlace(bitmap: Bitmap, onProgress: ((Float) -> Unit)? = null) {
        require(!bitmap.isRecycled) { "Cannot enhance a recycled bitmap." }
        if (bitmap.width < 3 || bitmap.height < 3) return

        val width = bitmap.width
        val height = bitmap.height
        val previous = IntArray(width)
        val current = IntArray(width)
        val next = IntArray(width)
        val output = IntArray(width)

        bitmap.getPixels(current, 0, width, 0, 0, width, 1)
        bitmap.getPixels(next, 0, width, 0, 1, width, 1)

        for (y in 1 until height - 1) {
            if (y == 1) {
                bitmap.getPixels(previous, 0, width, 0, 0, width, 1)
            } else {
                System.arraycopy(current, 0, previous, 0, width)
            }
            if (y + 1 < height - 1) {
                bitmap.getPixels(next, 0, width, 0, y + 1, width, 1)
            }

            for (x in 1 until width - 1) {
                val center = current[x]
                val luma = luma(center)
                val left = luma(current[x - 1])
                val right = luma(current[x + 1])
                val up = luma(previous[x])
                val down = luma(next[x])
                val diagonal = (
                    luma(previous[x - 1]) + luma(previous[x + 1]) +
                    luma(next[x - 1]) + luma(next[x + 1])
                ) * 0.25f

                val neighborhood = (left + right + up + down + diagonal * 4f) / 8f
                val detail = luma - neighborhood
                val gradient = (abs(left - right) + abs(up - down)) * 0.5f
                val edgeConfidence = ((gradient - 2.5f) / 18f).coerceIn(0f, 1f)
                val detailConfidence = ((abs(detail) - 2.0f) / 10f).coerceIn(0f, 1f)
                val strength = (0.18f + edgeConfidence * 0.34f) * detailConfidence
                val correction = (detail * strength).coerceIn(-10f, 10f)

                output[x] = if (strength <= 0.015f) center else {
                    val r = (Color.red(center) + correction).roundToInt().coerceIn(0, 255)
                    val g = (Color.green(center) + correction).roundToInt().coerceIn(0, 255)
                    val b = (Color.blue(center) + correction).roundToInt().coerceIn(0, 255)
                    Color.argb(Color.alpha(center), r, g, b)
                }
            }

            output[0] = current[0]
            output[width - 1] = current[width - 1]
            bitmap.setPixels(output, 0, width, 0, y, width, 1)

            val swap = previous.copyOf()
            System.arraycopy(current, 0, previous, 0, width)
            System.arraycopy(next, 0, current, 0, width)
            if (y + 2 < height) {
                bitmap.getPixels(next, 0, width, 0, y + 2, width, 1)
            }
            if (y % 128 == 0 || y == height - 2) {
                onProgress?.invoke((y - 1).toFloat() / (height - 2))
            }
        }
    }

    private fun luma(pixel: Int): Float =
        0.2126f * Color.red(pixel) + 0.7152f * Color.green(pixel) + 0.0722f * Color.blue(pixel)
}
