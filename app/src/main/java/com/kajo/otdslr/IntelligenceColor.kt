package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.pow
import kotlin.math.roundToInt

/** Non-destructive color finishing, always rendered from the selected camera-look base. */
object IntelligenceColor {
    fun apply(source: Bitmap, mode: String): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(source.width)
        for (y in 0 until source.height) {
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                var red = Color.red(pixel).toFloat()
                var green = Color.green(pixel).toFloat()
                var blue = Color.blue(pixel).toFloat()
                val luminance = 0.2126f * red + 0.7152f * green + 0.0722f * blue
                when (mode) {
                    "monochrome" -> {
                        val tone = ((luminance - 128f) * 1.045f + 128f).coerceIn(0f, 255f)
                        red = tone; green = tone; blue = tone
                    }
                    "natural" -> {
                        val saturation = 1.025f
                        val tone = (luminance - 128f) * 1.008f + 128f
                        red = (tone + (red - luminance) * saturation).coerceIn(0f, 255f)
                        green = (tone + (green - luminance) * saturation).coerceIn(0f, 255f)
                        blue = (tone + (blue - luminance) * saturation).coerceIn(0f, 255f)
                    }
                    "vivid", "vibrant" -> {
                        val chroma = maxOf(red, green, blue) - minOf(red, green, blue)
                        val saturation = if (mode == "vivid") 1.24f else
                            1f + 0.34f * (1f - chroma / 255f).coerceIn(0f, 1f).pow(1.25f)
                        val skinLike = red > green && green > blue && red - blue > 24f && red < 245f && green > 35f
                        val protection = if (mode == "vibrant" && skinLike) 0.62f else 1f
                        val sat = 1f + (saturation - 1f) * protection
                        val contrast = if (mode == "vivid") 1.055f else 1.018f
                        val tone = (luminance - 128f) * contrast + 128f
                        red = (tone + (red - luminance) * sat).coerceIn(0f, 255f)
                        green = (tone + (green - luminance) * sat).coerceIn(0f, 255f)
                        blue = (tone + (blue - luminance) * sat).coerceIn(0f, 255f)
                    }
                    else -> throw IllegalArgumentException("Unsupported color mode: $mode")
                }
                row[x] = Color.argb(alpha, red.roundToInt(), green.roundToInt(), blue.roundToInt())
            }
            output.setPixels(row, 0, source.width, 0, y, source.width, 1)
        }
        return output
    }
}
