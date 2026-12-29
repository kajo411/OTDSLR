package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/**
 * Lightweight camera-inspired color rendering.
 * These are creative looks, not official camera color profiles.
 */
object ImageEnhancer {
    private data class Profile(
        val saturation: Float,
        val contrast: Float,
        val red: Float,
        val green: Float,
        val blue: Float,
        val redOffset: Float,
        val greenOffset: Float,
        val blueOffset: Float
    )

    fun enhance(source: Bitmap, look: String, prompt: String = ""): Bitmap {
        val baseProfile = when (look) {
            "SONY" -> Profile(1.12f, 1.10f, 1.015f, 1.005f, 1.035f, -1f, 0f, 2.5f)
            "CANON" -> Profile(1.20f, 1.075f, 1.045f, 1.005f, 0.965f, 3.5f, 1.2f, -2f)
            "LEICA" -> Profile(0.92f, 1.19f, 1.045f, 1.015f, 0.975f, 2f, 0.5f, -1.5f)
            "FUJIFILM" -> Profile(1.15f, 1.12f, 1.025f, 1.015f, 0.985f, 2f, 1.5f, -1f)
            else -> Profile(1.08f, 1.085f, 1.015f, 1.005f, 0.99f, 1f, 0.5f, -0.5f)
        }
        val direction = prompt.lowercase()
        val saturationAdjust = when {
            "muted" in direction || "restrained color" in direction || "subtle color" in direction -> -0.045f
            "vibrant" in direction || "rich color" in direction -> 0.035f
            else -> 0f
        }
        val contrastAdjust = when {
            "gentle contrast" in direction || "soft contrast" in direction || "highlight roll-off" in direction -> -0.035f
            "punchy contrast" in direction || "deep shadows" in direction -> 0.025f
            else -> 0f
        }
        val warmth = when {
            "warm" in direction || "golden" in direction -> 1.5f
            "cool" in direction -> -1.2f
            else -> 0f
        }
        val profile = baseProfile.copy(
            saturation = (baseProfile.saturation + saturationAdjust).coerceIn(0.75f, 1.3f),
            contrast = (baseProfile.contrast + contrastAdjust).coerceIn(0.95f, 1.25f),
            redOffset = baseProfile.redOffset + warmth,
            blueOffset = baseProfile.blueOffset - warmth
        )
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val saturation = ColorMatrix().apply { setSaturation(profile.saturation) }
        val offset = 128f * (1f - profile.contrast)
        val tone = ColorMatrix(floatArrayOf(
            profile.red * profile.contrast, 0f, 0f, 0f, offset + profile.redOffset,
            0f, profile.green * profile.contrast, 0f, 0f, offset + profile.greenOffset,
            0f, 0f, profile.blue * profile.contrast, 0f, offset + profile.blueOffset,
            0f, 0f, 0f, 1f, 0f
        ))
        saturation.postConcat(tone)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(saturation)
        }
        Canvas(output).drawBitmap(source, 0f, 0f, paint)
        return output
    }
}
