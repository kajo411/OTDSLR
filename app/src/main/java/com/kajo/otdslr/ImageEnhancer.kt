package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Local Lightroom-inspired rendering. Each photo receives one automatically
 * selected creative profile after shared exposure, white-balance and tone work.
 * This edits decoded RGB pixels; it is not RAW processing or AI denoising.
 */
object ImageEnhancer {
    private data class AutoStats(
        val exposure: Float,
        val redGain: Float,
        val greenGain: Float,
        val blueGain: Float,
        val averageChroma: Float
    )

    private data class LocalLumaMap(
        val width: Int,
        val height: Int,
        val values: FloatArray
    )

    fun enhance(
        source: Bitmap,
        look: String,
        prompt: String = "",
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Bitmap {
        val profile = look.uppercase()
        val portrait = profile == "LEICA_PORTRAIT"
        val night = profile == "LEICA_NIGHT"
        val landscape = profile == "LEICA_LANDSCAPE"
        val monochrom = profile == "LEICA_MONOCHROM"
        val sceneChroma = stats.averageChroma.coerceIn(0.02f, 0.65f)

        onProgress(0.22f, "Measuring exposure and white balance")
        val stats = analyze(source)
        onProgress(0.34f, "Correcting exposure and color temperature")
        val exposureLimit = if (night) 1.36f else 1.28f
        val exposureGain = 2.0.pow(stats.exposure.toDouble()).toFloat()
            .coerceIn(0.78f, exposureLimit)

        // One profile per image: avoid stacking unrelated camera looks.
        val contrast = when {
            portrait -> 1.025f
            night -> 1.025f
            landscape -> 1.065f
            monochrom -> 1.075f
            else -> 1.04f
        }
        // Adaptive preset strength: restrained when the source is already vivid,
        // with a little color recovery for genuinely muted scenes.
        val saturationBase = when {
            monochrom -> 0f
            portrait -> 0.955f
            landscape -> 1.035f
            night -> 0.94f
            else -> 0.985f
        }
        val saturation = if (monochrom) 0f else
            (saturationBase + (0.22f - sceneChroma) * 0.12f).coerceIn(0.88f, 1.075f)
        val shadowLift = when {
            portrait -> 0.020f
            night -> 0.030f
            landscape -> 0.010f
            monochrom -> 0.014f
            else -> 0.014f
        }
        val highlightRollOff = when {
            portrait -> 0.075f
            night -> 0.145f
            landscape -> 0.095f
            monochrom -> 0.085f
            else -> 0.105f
        }
        val warmth = when {
            portrait -> 0.0014f
            night -> 0.0005f
            landscape -> 0.0003f
            monochrom -> 0f
            else -> 0.0008f
        }

        val redLut = buildToneLut(stats.redGain * exposureGain, contrast, shadowLift, highlightRollOff)
        val greenLut = buildToneLut(stats.greenGain * exposureGain, contrast, shadowLift, highlightRollOff)
        val blueLut = buildToneLut(stats.blueGain * exposureGain, contrast, shadowLift, highlightRollOff)

        onProgress(0.43f, "Mapping local light and lamp glow")
        // A low-resolution, blurred luminance map identifies broad bright veils
        // around lamps. It is used only to reduce excess light, never to sharpen.
        val localLuma = buildLocalLumaMap(source)
        val flareStrength = when {
            night -> 0.25f
            landscape -> 0.18f
            portrait -> 0.16f
            else -> 0.19f
        }
        onProgress(0.49f, "Building highlight recovery and tone curve")
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(source.width)
        val profileStage = when (profile) {
            "LEICA_PORTRAIT" -> "Applying Leica portrait color profile"
            "LEICA_LANDSCAPE" -> "Applying Leica landscape color profile"
            "LEICA_NIGHT" -> "Applying Leica night tonal profile"
            "LEICA_MONOCHROM" -> "Applying Leica monochrom tonal profile"
            else -> "Applying Leica natural color profile"
        }

        for (y in 0 until source.height) {
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val alpha = Color.alpha(pixel)
                var r = redLut[Color.red(pixel)]
                var g = greenLut[Color.green(pixel)]
                var b = blueLut[Color.blue(pixel)]

                val luma = (54 * r + 183 * g + 19 * b + 128) shr 8
                r = (luma + (r - luma) * saturation).roundToInt().coerceIn(0, 255)
                g = (luma + (g - luma) * saturation).roundToInt().coerceIn(0, 255)
                b = (luma + (b - luma) * saturation).roundToInt().coerceIn(0, 255)

                // Restrained split-toning inspired by film/LR workflows.
                // The tint is luminance-dependent and deliberately subtle:
                // portrait highlights stay gently warm; night shadows stay neutral-cool.
                val gradeLuma = (54 * r + 183 * g + 19 * b) / (256f * 255f)
                val shadowWeight = ((0.62f - gradeLuma) / 0.62f).coerceIn(0f, 1f)
                val highlightWeight = ((gradeLuma - 0.48f) / 0.52f).coerceIn(0f, 1f)
                val warmHighlight = when {
                    portrait -> 1.15f
                    night -> 0.25f
                    landscape -> 0.45f
                    else -> 0.55f
                } * highlightWeight
                val coolShadow = if (night) 0.85f else if (landscape) 0.25f else 0.10f
                r = (r + warmth * 255f + warmHighlight - coolShadow * shadowWeight * 0.25f)
                    .roundToInt().coerceIn(0, 255)
                g = (g + warmHighlight * 0.10f).roundToInt().coerceIn(0, 255)
                b = (b - warmth * 150f - warmHighlight * 0.55f +
                    coolShadow * shadowWeight).roundToInt().coerceIn(0, 255)

                // Lightroom-inspired highlight recovery: a smooth shoulder starts
                // before white clipping and compresses the brightest tones gradually.
                // RGB is scaled together so the lamp's remaining color is preserved.
                var brightLuma = (54 * r + 183 * g + 19 * b + 128) shr 8
                if (brightLuma > 172) {
                    val t = ((brightLuma - 172f) / 83f).coerceIn(0f, 1f)
                    val shoulder = t * t * (3f - 2f * t)
                    val reduction = shoulder * if (night) 39f else 34f
                    val compressed = (brightLuma - reduction).coerceAtLeast(1f)
                    val scale = (compressed / brightLuma.coerceAtLeast(1)).coerceIn(0.76f, 1f)
                    r = (r * scale).roundToInt().coerceIn(0, 255)
                    g = (g * scale).roundToInt().coerceIn(0, 255)
                    b = (b * scale).roundToInt().coerceIn(0, 255)
                    brightLuma = (54 * r + 183 * g + 19 * b + 128) shr 8
                }

                // Reduce localized light veiling around intense sources. The
                // low-frequency map avoids reacting to individual noisy pixels;
                // no detail is invented and no edge sharpening is applied.
                val mapX = (x * localLuma.width / source.width).coerceIn(0, localLuma.width - 1)
                val mapY = (y * localLuma.height / source.height).coerceIn(0, localLuma.height - 1)
                val localAverage = localLuma.values[mapY * localLuma.width + mapX]
                val sourceLuma = (54 * Color.red(pixel) + 183 * Color.green(pixel) +
                    19 * Color.blue(pixel)) / (256f * 255f)
                val localExcess = (sourceLuma - localAverage - 0.055f).coerceIn(0f, 0.38f)
                val highlightGate = ((sourceLuma - 0.48f) / 0.42f).coerceIn(0f, 1f)
                val veilAmount = (localExcess / 0.30f) * highlightGate * flareStrength
                if (veilAmount > 0.002f && brightLuma > 1) {
                    val scale = (1f - veilAmount).coerceIn(0.78f, 1f)
                    r = (r * scale).roundToInt().coerceIn(0, 255)
                    g = (g * scale).roundToInt().coerceIn(0, 255)
                    b = (b * scale).roundToInt().coerceIn(0, 255)
                }

                // Protect recognizable skin hues from excessive brightening or whitening.
                // Blend gently with the source rather than applying a beauty/skin filter.
                val sourceR = Color.red(pixel)
                val sourceG = Color.green(pixel)
                val sourceB = Color.blue(pixel)
                if (isLikelySkin(sourceR, sourceG, sourceB)) {
                    val sourceLuma = (54 * sourceR + 183 * sourceG + 19 * sourceB + 128) shr 8
                    val outputLuma = (54 * r + 183 * g + 19 * b + 128) shr 8
                    if (outputLuma > sourceLuma + 12) {
                        val blend = 0.32f
                        r = (r * (1f - blend) + sourceR * blend).roundToInt().coerceIn(0, 255)
                        g = (g * (1f - blend) + sourceG * blend).roundToInt().coerceIn(0, 255)
                        b = (b * (1f - blend) + sourceB * blend).roundToInt().coerceIn(0, 255)
                    }
                }
                row[x] = Color.argb(alpha, r, g, b)
            }
            output.setPixels(row, 0, source.width, 0, y, source.width, 1)
            if (y % 24 == 0 || y == source.height - 1) {
                val fraction = (y + 1f) / source.height.coerceAtLeast(1)
                onProgress(0.52f + fraction * 0.43f, profileStage)
            }
        }
        onProgress(0.98f, "Finalizing image")
        return output
    }

    private fun buildLocalLumaMap(bitmap: Bitmap): LocalLumaMap {
        val maxSide = 512
        val scale = min(1f, maxSide.toFloat() / max(bitmap.width, bitmap.height))
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, width, height, true)
        val values = FloatArray(width * height)
        val row = IntArray(width)
        for (y in 0 until height) {
            small.getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width) {
                val p = row[x]
                values[y * width + x] =
                    (54 * Color.red(p) + 183 * Color.green(p) + 19 * Color.blue(p)) / (256f * 255f)
            }
        }
        if (small !== bitmap) small.recycle()

        // Two modest box-blur passes approximate a soft local-light field.
        // This deliberately removes pixel-scale variation from the detector,
        // so sensor/JPEG noise is not mistaken for a flare structure.
        val radius = (max(width, height) / 64).coerceIn(3, 9)
        val horizontal = FloatArray(values.size)
        val blurred = FloatArray(values.size)
        for (y in 0 until height) {
            var sum = 0f
            for (x in -radius..radius) sum += values[y * width + x.coerceIn(0, width - 1)]
            for (x in 0 until width) {
                horizontal[y * width + x] = sum / (radius * 2 + 1)
                val removeX = (x - radius).coerceIn(0, width - 1)
                val addX = (x + radius + 1).coerceIn(0, width - 1)
                sum += values[y * width + addX] - values[y * width + removeX]
            }
        }
        for (x in 0 until width) {
            var sum = 0f
            for (y in -radius..radius) sum += horizontal[y.coerceIn(0, height - 1) * width + x]
            for (y in 0 until height) {
                blurred[y * width + x] = sum / (radius * 2 + 1)
                val removeY = (y - radius).coerceIn(0, height - 1)
                val addY = (y + radius + 1).coerceIn(0, height - 1)
                sum += horizontal[addY * width + x] - horizontal[removeY * width + x]
            }
        }
        return LocalLumaMap(width, height, blurred)
    }

    private fun isLikelySkin(r: Int, g: Int, b: Int): Boolean {
        return r > 65 && g > 30 && r > g && g >= b &&
            (r - g) > 8 && (g - b) > 4 &&
            r.toFloat() / (g + 1) in 1.03f..1.85f &&
            g.toFloat() / (b + 1) in 1.02f..2.1f
    }

    private fun buildToneLut(
        channelGain: Float,
        contrast: Float,
        shadowLift: Float,
        highlightRollOff: Float
    ): IntArray = IntArray(256) { index ->
        var value = (index / 255f * channelGain).coerceIn(0f, 1f)
        value = ((value - 0.45f) * contrast + 0.45f).coerceIn(0f, 1f)
        if (value < 0.48f) {
            val depth = (0.48f - value) / 0.48f
            value += shadowLift * depth * depth
        }
        if (value > 0.70f) {
            val highlight = ((value - 0.70f) / 0.30f).coerceIn(0f, 1f)
            value -= highlightRollOff * highlight * highlight * 0.30f
        }
        val midtoneShape = (value - 0.5f) * (1f - abs(2f * value - 1f))
        value = (value + midtoneShape * 0.035f).coerceIn(0f, 1f)
        (value * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun analyze(bitmap: Bitmap): AutoStats {
        val maxSide = 192
        val scale = min(1f, maxSide.toFloat() / max(bitmap.width, bitmap.height))
        val sample = if (scale < 1f) Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true
        ) else bitmap

        var totalLuma = 0.0
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var chroma = 0.0
        var count = 0
        val row = IntArray(sample.width)
        for (y in 0 until sample.height) {
            sample.getPixels(row, 0, sample.width, 0, y, sample.width, 1)
            for (pixel in row) {
                val r = Color.red(pixel) / 255.0
                val g = Color.green(pixel) / 255.0
                val b = Color.blue(pixel) / 255.0
                totalLuma += 0.2126 * r + 0.7152 * g + 0.0722 * b
                red += r
                green += g
                blue += b
                chroma += max(r, max(g, b)) - min(r, min(g, b))
                count++
            }
        }
        if (sample !== bitmap) sample.recycle()

        val n = count.coerceAtLeast(1)
        val meanLuma = (totalLuma / n).toFloat().coerceAtLeast(0.06f)
        val exposure = (kotlin.math.ln(0.43f / meanLuma) / kotlin.math.ln(2f) * 0.38f)
            .coerceIn(-0.35f, 0.35f)
        val avgR = (red / n).coerceAtLeast(0.04)
        val avgG = (green / n).coerceAtLeast(0.04)
        val avgB = (blue / n).coerceAtLeast(0.04)
        val neutral = (avgR + avgG + avgB) / 3.0
        val redGain = (neutral / avgR).pow(0.12).toFloat().coerceIn(0.97f, 1.03f)
        val greenGain = (neutral / avgG).pow(0.12).toFloat().coerceIn(0.97f, 1.03f)
        val blueGain = (neutral / avgB).pow(0.12).toFloat().coerceIn(0.97f, 1.03f)
        val averageChroma = (chroma / n).toFloat()
        return AutoStats(exposure, redGain, greenGain, blueGain, averageChroma)
    }
}
