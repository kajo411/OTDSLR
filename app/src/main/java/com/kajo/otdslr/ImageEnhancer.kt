package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/**
 * Fast local tone pass used by the first OTDSLR milestone.
 * It deliberately avoids fake depth blur and synthetic facial detail.
 */
object ImageEnhancer {
    fun enhance(source: Bitmap, look: String): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val (saturation, contrast, warmth) = when (look) {
            "SONY" -> Triple(1.045f, 1.045f, 0.5f)
            "CANON" -> Triple(1.075f, 1.035f, 2.0f)
            "LEICA" -> Triple(0.99f, 1.075f, 1.5f)
            "FUJIFILM" -> Triple(1.065f, 1.05f, 2.5f)
            else -> Triple(1.035f, 1.05f, 1.0f)
        }
        val saturationMatrix = ColorMatrix().apply { setSaturation(saturation) }
        val offset = 128f * (1f - contrast)
        val toneMatrix = ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, offset + warmth,
            0f, contrast, 0f, 0f, offset,
            0f, 0f, contrast, 0f, offset - warmth,
            0f, 0f, 0f, 1f, 0f
        ))
        saturationMatrix.postConcat(toneMatrix)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(saturationMatrix)
        }
        Canvas(output).drawBitmap(source, 0f, 0f, paint)
        return output
    }
}
