package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * Lightweight creative looks applied after automatic scene correction.
 * These are original Lightroom-inspired adjustments, not Adobe presets or code.
 */
object LightroomPresetEditor {
    fun apply(
        source: Bitmap,
        preset: String,
        onProgress: (Float) -> Unit = {}
    ): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(source.width)
        val cinematic = preset == "Cinematic"
        val film = preset == "Film"
        val contrast = when {
            cinematic -> 1.075f
            film -> 0.965f
            else -> 1.025f
        }
        val saturation = when {
            cinematic -> 0.91f
            film -> 0.88f
            else -> 1.025f
        }
        val blackLift = if (film) 7.0f else if (cinematic) 2.0f else 0.0f

        for (y in 0 until source.height) {
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val p = row[x]
                val originalR = Color.red(p).toFloat()
                val originalG = Color.green(p).toFloat()
                val originalB = Color.blue(p).toFloat()
                val luma = 0.2126f * originalR + 0.7152f * originalG + 0.0722f * originalB
                val normalized = luma / 255f
                val shadow = ((0.55f - normalized) / 0.55f).coerceIn(0f, 1f)
                val highlight = ((normalized - 0.48f) / 0.52f).coerceIn(0f, 1f)
                val shaped = (((normalized - 0.45f) * contrast + 0.45f) * 255f +
                    blackLift * shadow).coerceIn(0f, 255f)
                val chromaR = originalR - luma
                val chromaG = originalG - luma
                val chromaB = originalB - luma
                var r = shaped + chromaR * saturation
                var g = shaped + chromaG * saturation
                var b = shaped + chromaB * saturation

                when (preset) {
                    "Cinematic" -> {
                        r += 2.8f * highlight - 0.8f * shadow
                        g += 0.8f * highlight
                        b += 2.4f * shadow
                    }
                    "Film" -> {
                        r += 2.0f * highlight + 0.8f * shadow
                        g += 0.8f * highlight + 0.5f * shadow
                        b += 0.3f * highlight + 0.8f * shadow
                    }
                    else -> {
                        r += 0.8f * highlight
                        b -= 0.35f * highlight
                    }
                }
                row[x] = Color.argb(
                    Color.alpha(p),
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
