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
            // Conservative starting points informed by real-world camera sample galleries.
            // These are subtle creative approximations, not official camera profiles.
            "SONY" -> Profile(1.025f, 1.025f, 1.005f, 1.002f, 1.008f, -0.2f, 0f, 0.3f)
            "CANON" -> Profile(1.045f, 1.025f, 1.012f, 1.003f, 0.995f, 0.4f, 0.1f, -0.2f)
            "LEICA" -> Profile(0.985f, 1.04f, 1.01f, 1.004f, 0.995f, 0.25f, 0.05f, -0.15f)
            "FUJIFILM" -> Profile(1.035f, 1.03f, 1.006f, 1.008f, 1.0f, 0.2f, 0.2f, -0.1f)
            else -> Profile(1.015f, 1.02f, 1.004f, 1.002f, 1.0f, 0.1f, 0.05f, -0.05f)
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
