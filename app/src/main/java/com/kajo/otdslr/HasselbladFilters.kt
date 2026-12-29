package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * Original Hasselblad-inspired color interpretations.
 * These are not Hasselblad camera profiles, HNCS code, or proprietary presets.
 */
object HasselbladFilterEditor {
    fun apply(
        source: Bitmap,
        filter: String,
        onProgress: (Float) -> Unit = {}
    ): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(source.width)
        val contrast = when (filter) {
            "Radiant" -> 1.035f
            "Deep" -> 1.065f
            else -> 1.015f
        }
        val saturation = when (filter) {
            "Radiant" -> 1.075f
            "Deep" -> 0.94f
            else -> 1.015f
        }
        val blackLift = if (filter == "Deep") 0f else 1.5f

        for (y in 0 until source.height) {
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val r0 = Color.red(pixel).toFloat()
                val g0 = Color.green(pixel).toFloat()
                val b0 = Color.blue(pixel).toFloat()
                val luma = 0.2126f * r0 + 0.7152f * g0 + 0.0722f * b0
                val normalized = luma / 255f
                val shadow = ((0.48f - normalized) / 0.48f).coerceIn(0f, 1f)
                val highlight = ((normalized - 0.55f) / 0.45f).coerceIn(0f, 1f)
                val shaped = (((normalized - 0.45f) * contrast + 0.45f) * 255f +
                    blackLift * shadow).coerceIn(0f, 255f)
                val chromaScale = saturation * (1f - 0.035f * shadow - 0.045f * highlight)
                var r = shaped + (r0 - luma) * chromaScale
                var g = shaped + (g0 - luma) * chromaScale
                var b = shaped + (b0 - luma) * chromaScale

                when (filter) {
                    "Radiant" -> {
                        // Bright, open color with restrained warmth in highlights.
                        r += 2.2f * highlight
                        g += 0.6f * highlight
                        b -= 0.8f * highlight
                        b += 0.35f * shadow
                    }
                    "Deep" -> {
                        // Richer tonal density without crushing shadow information.
                        r -= 0.5f * shadow
                        g -= 0.2f * shadow
                        b += 0.65f * shadow
                    }
                    else -> {
                        // Neutral, balanced color with a gentle warm highlight bias.
                        r += 0.8f * highlight
                        g += 0.25f * highlight
                        b -= 0.35f * highlight
                    }
                }
                row[x] = Color.argb(
                    Color.alpha(pixel),
                    r.roundToInt().coerceIn(0, 255),
                    g.roundToInt().coerceIn(0, 255),
                    b.roundToInt().coerceIn(0, 255)
                )
            }
            output.setPixels(row, 0, source.width, 0, y, source.width, 1)
            if (y % 32 == 0 || y == source.height - 1) {
                onProgress((y + 1f) / source.height.coerceAtLeast(1))
            }
        }
        return output
    }
}
