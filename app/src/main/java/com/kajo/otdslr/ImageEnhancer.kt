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
        val natural = profile == "NATURAL" || profile == "LEICA_NATURAL"
        val portrait = profile == "LEICA_PORTRAIT"
        val night = profile == "LEICA_NIGHT"
        val landscape = profile == "LEICA_LANDSCAPE"
        val monochrom = profile == "LEICA_MONOCHROM"
        val digicam = profile.startsWith("DIGICAM_")
        val digicamFlash = profile == "DIGICAM_FLASH"
        val digicamY2k = profile == "DIGICAM_Y2K"
        val hasselblad = profile.startsWith("HASSELBLAD_")
        val hasselbladPortrait = profile == "HASSELBLAD_PORTRAIT"
        val hasselbladLandscape = profile == "HASSELBLAD_LANDSCAPE"
        val hasselbladBw = profile == "HASSELBLAD_BW"
        val nikon = profile.startsWith("NIKON_Z9_")
        val nikonPortrait = profile == "NIKON_Z9_PORTRAIT" || profile == "NIKON_Z9_RICH_TONE_PORTRAIT"
        val nikonRichPortrait = profile == "NIKON_Z9_RICH_TONE_PORTRAIT"
        val nikonLandscape = profile == "NIKON_Z9_LANDSCAPE"
        val nikonVivid = profile == "NIKON_Z9_VIVID"
        val nikonFlat = profile == "NIKON_Z9_FLAT"
        val nikonMono = profile == "NIKON_Z9_MONOCHROME"
        val leicaCamera = profile.startsWith("LEICA_CAMERA_")
        val leicaNatural = profile == "LEICA_CAMERA_NATURAL"
        val leicaVivid = profile == "LEICA_CAMERA_VIVID"
        val leicaMono = profile == "LEICA_CAMERA_MONOCHROME"
        val leicaMonoHighContrast = profile == "LEICA_CAMERA_MONOCHROME_HC"
        val monochromeOutput = monochrom || hasselbladBw || nikonMono || leicaMono || leicaMonoHighContrast
        onProgress(0.22f, "Measuring exposure and white balance")
        val stats = analyze(source)
        // Independent scene-aware development decision; camera looks remain creative grades.
        val develop = AdaptiveDevelopEngine.analyze(source)
        // Snapseed-style Tune Image is parameter-driven, but all values are chosen automatically per photo.
        val tune = SnapseedAutoTuneEngine.analyze(source)
        val sceneChroma = stats.averageChroma.coerceIn(0.02f, 0.65f)
        onProgress(0.34f, "Correcting exposure and color temperature")
        val exposureLimit = if (night) 1.36f else 1.28f
        val exposureBias = when {
            digicamFlash -> 1.06f
            digicamY2k -> 1.035f
            else -> 1f
        }
        val autoTuneExposure = 2.0.pow((tune.exposureEv + tune.brightnessEv).toDouble()).toFloat()
        val exposureGain = (2.0.pow(stats.exposure.toDouble()).toFloat() * exposureBias * develop.exposureGain * autoTuneExposure)
            .coerceIn(0.72f, exposureLimit)

        // One profile per image: avoid stacking unrelated camera looks.
        // Keep every named look visibly distinct even when the source photo
        // is already well exposed. These are restrained creative grades, not
        // vendor camera profiles.
        val contrastBase = when {
            natural -> 1.025f
            portrait -> 1.035f
            night -> 1.075f
            landscape -> 1.085f
            monochrom -> 1.105f
            hasselbladPortrait -> 1.025f
            hasselbladLandscape -> 1.075f
            hasselbladBw -> 1.095f
            hasselblad -> 1.035f
            nikonFlat || profile == "NIKON_Z9_NEUTRAL" || leicaNatural -> 1.018f
            nikonRichPortrait -> 1.035f
            nikonLandscape || nikonVivid || leicaVivid -> 1.075f
            leicaMonoHighContrast -> 1.13f
            nikonMono || leicaMono -> 1.08f
            digicamFlash -> 1.145f
            digicamY2k -> 1.105f
            profile == "DIGICAM_CCD" -> 1.115f
            else -> 1.045f
        }
        val contrast = contrastBase * develop.contrastScale * tune.contrastScale * tune.ambienceContrast
        // Adaptive preset strength: restrained when the source is already vivid,
        // with a little color recovery for genuinely muted scenes.
        val saturationBase = when {
            monochrom -> 0f
            hasselbladBw -> 0f
            natural -> 1.00f
            hasselbladPortrait -> 1.015f
            hasselbladLandscape -> 1.105f
            hasselblad -> 1.025f
            nikonFlat || profile == "NIKON_Z9_NEUTRAL" || leicaNatural -> 0.99f
            nikonPortrait -> 1.015f
            nikonLandscape || nikonVivid || leicaVivid -> 1.12f
            leicaCamera -> 1.02f
            portrait -> 1.025f
            landscape -> 1.14f
            night -> 1.035f
            digicamFlash -> 1.12f
            digicamY2k -> 1.22f
            profile == "DIGICAM_CCD" -> 1.20f
            else -> 1.045f
        }
        val saturation = if (monochromeOutput) 0f else
            ((saturationBase + (0.24f - sceneChroma) * 0.12f) * develop.saturationScale * tune.saturationScale).coerceIn(0.82f, 1.28f)
        val shadowLift = when {
            natural -> 0.007f
            portrait -> 0.008f
            night -> 0.012f
            landscape -> 0.006f
            monochrom -> 0.008f
            hasselbladPortrait -> 0.010f
            hasselbladLandscape -> 0.004f
            hasselblad -> 0.006f
            nikonPortrait -> 0.010f
            nikonFlat || profile == "NIKON_Z9_NEUTRAL" || leicaNatural -> 0.009f
            nikonLandscape || nikonVivid || leicaVivid -> 0.004f
            digicamFlash -> 0.002f
            digicamY2k -> 0.010f
            digicam -> 0.004f
            else -> 0.007f
        } + develop.shadowLift + tune.shadowLift
        val highlightRollOff = when {
            natural -> 0.060f
            portrait -> 0.045f
            night -> 0.075f
            landscape -> 0.055f
            monochrom -> 0.050f
            hasselbladPortrait -> 0.060f
            hasselbladLandscape -> 0.065f
            hasselblad -> 0.070f
            nikonPortrait -> 0.070f
            nikonFlat || profile == "NIKON_Z9_NEUTRAL" || leicaNatural -> 0.075f
            nikonLandscape || nikonVivid || leicaVivid -> 0.050f
            leicaMonoHighContrast -> 0.035f
            digicamFlash -> 0.028f
            digicamY2k -> 0.060f
            digicam -> 0.042f
            else -> 0.050f
        } + develop.highlightCompression + tune.highlightCompression
        val warmth = when {
            natural -> 0.00005f
            portrait -> 0.00045f
            night -> 0.0002f
            landscape -> 0.00015f
            monochrom -> 0f
            hasselbladPortrait -> 0.00035f
            hasselbladLandscape -> 0.00012f
            hasselblad -> 0.00018f
            nikonPortrait -> 0.00030f
            nikonFlat || profile == "NIKON_Z9_NEUTRAL" || leicaNatural -> 0.00010f
            leicaMono || leicaMonoHighContrast || nikonMono -> 0f
            digicamFlash -> 0.0012f
            digicamY2k -> 0.0040f
            digicam -> 0.0018f
            else -> 0.00025f
        } + tune.warmthBias

        val redLut = buildToneLut(stats.redGain * exposureGain, contrast, shadowLift, highlightRollOff)
        val greenLut = buildToneLut(stats.greenGain * exposureGain, contrast, shadowLift, highlightRollOff)
        val blueLut = buildToneLut(stats.blueGain * exposureGain, contrast, shadowLift, highlightRollOff)

        onProgress(0.43f, "Mapping local light and lamp glow")
        // A low-resolution, blurred luminance map identifies broad bright veils
        // around lamps. It is used only to reduce excess light, never to sharpen.
        val localLuma = buildLocalLumaMap(source)
        val flareStrength = when {
            natural -> 0.06f
            night -> 0.14f
            landscape -> 0.10f
            portrait -> 0.08f
            else -> 0.10f
        }
        onProgress(0.49f, "Building highlight recovery and tone curve")
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        // Process in small row tiles: fewer Bitmap/JNI crossings than one call
        // per row, without allocating a full-frame second pixel buffer.
        val tileHeight = 24
        val pixelTile = IntArray(source.width * tileHeight)
        val outputTile = IntArray(source.width * tileHeight)
        // Map the low-resolution light field smoothly onto the full-resolution
        // image. Nearest-neighbour lookup created visible block boundaries in
        // broad gradients; bilinear sampling keeps local-light correction continuous.
        val mapX0 = IntArray(source.width)
        val mapX1 = IntArray(source.width)
        val mapXT = FloatArray(source.width)
        for (x in 0 until source.width) {
            val position = (((x + 0.5f) * localLuma.width / source.width) - 0.5f)
                .coerceIn(0f, (localLuma.width - 1).toFloat())
            val lower = position.toInt()
            mapX0[x] = lower
            mapX1[x] = min(lower + 1, localLuma.width - 1)
            mapXT[x] = position - lower
        }
        val mapY0 = IntArray(source.height)
        val mapY1 = IntArray(source.height)
        val mapYT = FloatArray(source.height)
        for (y in 0 until source.height) {
            val position = (((y + 0.5f) * localLuma.height / source.height) - 0.5f)
                .coerceIn(0f, (localLuma.height - 1).toFloat())
            val lower = position.toInt()
            mapY0[y] = lower
            mapY1[y] = min(lower + 1, localLuma.height - 1)
            mapYT[y] = position - lower
        }
        val profileStage = when (profile) {
            "NATURAL" -> "Applying Natural camera color profile"
            "LEICA_PORTRAIT" -> "Applying Leica portrait color profile"
            "DIGICAM_CCD" -> "Applying CCD digicam color response"
            "DIGICAM_FLASH" -> "Applying direct-flash digicam look"
            "DIGICAM_Y2K" -> "Applying Y2K digicam color grade"
            "LEICA_LANDSCAPE" -> "Applying Leica landscape color profile"
            "LEICA_NIGHT" -> "Applying Leica night tonal profile"
            "LEICA_MONOCHROM" -> "Applying Leica monochrom tonal profile"
            "HASSELBLAD_NATURAL_COLOR" -> "Applying Hasselblad-inspired natural color"
            "HASSELBLAD_PORTRAIT" -> "Applying Hasselblad-inspired portrait color"
            "HASSELBLAD_LANDSCAPE" -> "Applying Hasselblad-inspired landscape color"
            "HASSELBLAD_BW" -> "Applying Hasselblad-inspired monochrome tone"
            "NIKON_Z9_STANDARD" -> "Applying Nikon Z9-inspired Standard Picture Control"
            "NIKON_Z9_NEUTRAL" -> "Applying Nikon Z9-inspired Neutral Picture Control"
            "NIKON_Z9_VIVID" -> "Applying Nikon Z9-inspired Vivid Picture Control"
            "NIKON_Z9_PORTRAIT" -> "Applying Nikon Z9-inspired Portrait Picture Control"
            "NIKON_Z9_RICH_TONE_PORTRAIT" -> "Applying Nikon Z9-inspired Rich Tone Portrait"
            "NIKON_Z9_LANDSCAPE" -> "Applying Nikon Z9-inspired Landscape Picture Control"
            "NIKON_Z9_FLAT" -> "Applying Nikon Z9-inspired Flat Picture Control"
            "NIKON_Z9_MONOCHROME" -> "Applying Nikon Z9-inspired Monochrome"
            "LEICA_CAMERA_STANDARD" -> "Applying Leica-inspired Standard Film Look"
            "LEICA_CAMERA_NATURAL" -> "Applying Leica-inspired Natural Film Look"
            "LEICA_CAMERA_VIVID" -> "Applying Leica-inspired Vivid Film Look"
            "LEICA_CAMERA_MONOCHROME" -> "Applying Leica-inspired Monochrome"
            "LEICA_CAMERA_MONOCHROME_HC" -> "Applying Leica-inspired Monochrome High Contrast"
            else -> "Applying Leica natural color profile"
        }

        for (tileTop in 0 until source.height step tileHeight) {
            val tileRows = min(tileHeight, source.height - tileTop)
            source.getPixels(pixelTile, 0, source.width, 0, tileTop, source.width, tileRows)
            for (tileY in 0 until tileRows) {
                val y = tileTop + tileY
                val rowOffset = tileY * source.width
                val mapYTop = mapY0[y]
                val mapYBottom = mapY1[y]
                val mapYBlend = mapYT[y]
                val topOffset = mapYTop * localLuma.width
                val bottomOffset = mapYBottom * localLuma.width
                for (x in 0 until source.width) {
                    val pixel = pixelTile[rowOffset + x]
                val alpha = Color.alpha(pixel)
                var r = redLut[Color.red(pixel)]
                var g = greenLut[Color.green(pixel)]
                var b = blueLut[Color.blue(pixel)]

                val luma = (54 * r + 183 * g + 19 * b + 128) shr 8
                val sourceRForColor = Color.red(pixel)
                val sourceGForColor = Color.green(pixel)
                val sourceBForColor = Color.blue(pixel)
                val skinColor = (portrait || hasselbladPortrait || nikonPortrait) && isLikelySkin(sourceRForColor, sourceGForColor, sourceBForColor)
                // HNCS-inspired adaptive chroma: retain subtle hue differences
                // through shadows and highlights instead of applying one strong
                // saturation push to every pixel. This is an independent,
                // non-proprietary approximation, not Hasselblad's HNCS/LUT.
                val normalizedLuma = luma / 255f
                val shadowWeight = ((0.48f - normalizedLuma) / 0.48f).coerceIn(0f, 1f)
                val highlightWeight = ((normalizedLuma - 0.58f) / 0.42f).coerceIn(0f, 1f)
                val tonalChroma = 1f - shadowWeight * 0.035f - highlightWeight * 0.055f
                val skinProtection = if (skinColor) 0.94f else 1f
                val adaptiveSaturation = (saturation * tonalChroma * skinProtection).coerceIn(0.84f, 1.26f)
                r = (luma + (r - luma) * adaptiveSaturation).roundToInt().coerceIn(0, 255)
                g = (luma + (g - luma) * adaptiveSaturation).roundToInt().coerceIn(0, 255)
                b = (luma + (b - luma) * adaptiveSaturation).roundToInt().coerceIn(0, 255)

                // Restrained split-toning inspired by film/LR workflows.
                // The tint is luminance-dependent and deliberately subtle:
                // portrait highlights stay gently warm; night shadows stay neutral-cool.
                val gradeLuma = (54 * r + 183 * g + 19 * b) / (256f * 255f)
                val gradeShadowWeight = ((0.62f - gradeLuma) / 0.62f).coerceIn(0f, 1f)
                val gradeHighlightWeight = ((gradeLuma - 0.48f) / 0.52f).coerceIn(0f, 1f)
                val warmHighlight = when {
                    natural -> 0.08f
                    portrait -> 0.38f
                    digicamY2k -> 5.0f
                    hasselbladPortrait -> 0.28f
                    hasselblad -> 0.12f
                    digicamFlash -> 1.2f
                    digicam -> 2.2f
                    night -> 0.12f
                    landscape -> 0.18f
                    else -> 0.20f
                } * gradeHighlightWeight
                val coolShadow = when {
                    natural -> 0.02f
                    night -> 0.22f
                    landscape -> 0.08f
                    digicamY2k -> 2.4f
                    hasselbladLandscape -> 0.12f
                    hasselblad -> 0.04f
                    digicam -> 1.2f
                    else -> 0.025f
                }
                r = (r + warmth * 255f + warmHighlight - coolShadow * gradeShadowWeight * 0.25f)
                    .roundToInt().coerceIn(0, 255)
                g = (g + warmHighlight * 0.10f).roundToInt().coerceIn(0, 255)
                b = (b - warmth * 150f - warmHighlight * 0.55f +
                    coolShadow * gradeShadowWeight).roundToInt().coerceIn(0, 255)

                // Signature color response for each preset. Kept in the main
                // pixel pass so stronger looks do not require another full-image
                // traversal or an extra bitmap allocation.
                val midtoneWeight = (1f - abs(gradeLuma - 0.50f) / 0.50f).coerceIn(0f, 1f)
                val shadowTone = ((0.58f - gradeLuma) / 0.58f).coerceIn(0f, 1f)
                val highlightTone = ((gradeLuma - 0.48f) / 0.52f).coerceIn(0f, 1f)
                when (profile) {
                    "LEICA_PORTRAIT" -> {
                        r += (1.15f * highlightTone).roundToInt()
                        g += (0.30f * highlightTone).roundToInt()
                        b -= (0.55f * highlightTone).roundToInt()
                    }
                    "LEICA_NIGHT" -> {
                        r -= (1.0f * shadowTone).roundToInt()
                        g += (0.25f * shadowTone).roundToInt()
                        b += (2.8f * shadowTone).roundToInt()
                        r += (1.2f * highlightTone).roundToInt()
                    }
                    "LEICA_LANDSCAPE" -> {
                        g += (2.0f * midtoneWeight).roundToInt()
                        b += (1.35f * midtoneWeight).roundToInt()
                        r += (0.45f * highlightTone).roundToInt()
                    }
                    "DIGICAM_CCD" -> {
                        r += (1.8f * highlightTone).roundToInt()
                        g += (0.45f * midtoneWeight).roundToInt()
                        b += (1.5f * shadowTone).roundToInt()
                    }
                    "DIGICAM_FLASH" -> {
                        val flashCurve = (gradeLuma - 0.42f) * 0.075f * 255f
                        r += (flashCurve + 0.8f * highlightTone).roundToInt()
                        g += (flashCurve * 0.92f).roundToInt()
                        b += (flashCurve * 0.82f - 0.45f * highlightTone).roundToInt()
                    }
                    "DIGICAM_Y2K" -> {
                        r += (2.6f * highlightTone + 0.7f * shadowTone).roundToInt()
                        g -= (0.35f * shadowTone).roundToInt()
                        b += (2.0f * shadowTone - 1.0f * highlightTone).roundToInt()
                    }
                    "HASSELBLAD_NATURAL_COLOR" -> {
                        r += (0.45f * highlightTone).roundToInt()
                        g += (0.18f * midtoneWeight).roundToInt()
                        b -= (0.30f * highlightTone).roundToInt()
                    }
                    "HASSELBLAD_PORTRAIT" -> {
                        r += (0.55f * highlightTone).roundToInt()
                        g += (0.22f * highlightTone).roundToInt()
                        b -= (0.28f * highlightTone).roundToInt()
                    }
                    "HASSELBLAD_LANDSCAPE" -> {
                        g += (1.0f * midtoneWeight).roundToInt()
                        b += (0.75f * midtoneWeight).roundToInt()
                    }
                    "HASSELBLAD_BW" -> {
                        r += (0.35f * highlightTone).roundToInt()
                        b -= (0.35f * shadowTone).roundToInt()
                    }
                    "NIKON_Z9_STANDARD" -> {
                        r += (0.35f * midtoneWeight).roundToInt()
                        g += (0.25f * midtoneWeight).roundToInt()
                    }
                    "NIKON_Z9_NEUTRAL", "NIKON_Z9_FLAT" -> {
                        r -= (0.20f * highlightTone).roundToInt()
                        b += (0.15f * shadowTone).roundToInt()
                    }
                    "NIKON_Z9_VIVID" -> {
                        r += (0.65f * midtoneWeight).roundToInt()
                        g += (0.85f * midtoneWeight).roundToInt()
                        b += (0.70f * midtoneWeight).roundToInt()
                    }
                    "NIKON_Z9_PORTRAIT", "NIKON_Z9_RICH_TONE_PORTRAIT" -> {
                        r += ((if (nikonRichPortrait) 0.95f else 0.55f) * highlightTone).roundToInt()
                        g += (0.30f * highlightTone).roundToInt()
                        b -= (0.35f * highlightTone).roundToInt()
                    }
                    "NIKON_Z9_LANDSCAPE" -> {
                        g += (1.15f * midtoneWeight).roundToInt()
                        b += (0.90f * midtoneWeight).roundToInt()
                    }
                    "LEICA_CAMERA_STANDARD" -> {
                        r += (0.25f * highlightTone).roundToInt()
                        g += (0.15f * midtoneWeight).roundToInt()
                    }
                    "LEICA_CAMERA_NATURAL" -> {
                        r += (0.18f * highlightTone).roundToInt()
                        b += (0.10f * shadowTone).roundToInt()
                    }
                    "LEICA_CAMERA_VIVID" -> {
                        r += (0.55f * midtoneWeight).roundToInt()
                        g += (0.65f * midtoneWeight).roundToInt()
                        b += (0.60f * midtoneWeight).roundToInt()
                    }
                    "LEICA_CAMERA_MONOCHROME" -> {
                        r += (0.20f * highlightTone).roundToInt()
                    }
                    "LEICA_CAMERA_MONOCHROME_HC" -> {
                        r += (1.0f * highlightTone).roundToInt()
                        b -= (0.8f * shadowTone).roundToInt()
                    }
                }
                // Lightroom-inspired highlight recovery: a smooth shoulder starts
                // before white clipping and compresses the brightest tones gradually.
                // RGB is scaled together so the lamp's remaining color is preserved.
                var brightLuma = (54 * r + 183 * g + 19 * b + 128) shr 8
                if (brightLuma > 172) {
                    val t = ((brightLuma - 172f) / 83f).coerceIn(0f, 1f)
                    val shoulder = t * t * (3f - 2f * t)
                    val reduction = shoulder * when {
                        digicamFlash -> 15f
                        digicam -> 18f
                        night -> 25f
                        else -> 20f
                    }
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
                val x0 = mapX0[x]
                val x1 = mapX1[x]
                val xBlend = mapXT[x]
                val topLeft = localLuma.values[topOffset + x0]
                val topRight = localLuma.values[topOffset + x1]
                val bottomLeft = localLuma.values[bottomOffset + x0]
                val bottomRight = localLuma.values[bottomOffset + x1]
                val topValue = topLeft + (topRight - topLeft) * xBlend
                val bottomValue = bottomLeft + (bottomRight - bottomLeft) * xBlend
                val localAverage = topValue + (bottomValue - topValue) * mapYBlend
                val sourceLuma = (54 * sourceRForColor + 183 * sourceGForColor +
                    19 * sourceBForColor) / (256f * 255f)
                val localExcess = (sourceLuma - localAverage - 0.075f).coerceIn(0f, 0.30f)
                val highlightGate = ((sourceLuma - 0.54f) / 0.40f).coerceIn(0f, 1f)
                // Preserve actual light emitters and fine edges; only gently
                // attenuate broad, low-frequency veiling around bright regions.
                val emitterProtection = (1f - ((sourceLuma - 0.94f) / 0.06f).coerceIn(0f, 1f))
                val veilAmount = (localExcess / 0.30f) * highlightGate * flareStrength * emitterProtection
                if (veilAmount > 0.003f && brightLuma > 1) {
                    val scale = (1f - veilAmount).coerceIn(0.88f, 1f)
                    r = (r * scale).roundToInt().coerceIn(0, 255)
                    g = (g * scale).roundToInt().coerceIn(0, 255)
                    b = (b * scale).roundToInt().coerceIn(0, 255)
                }

                // Protect recognizable skin hues from excessive brightening or whitening.
                // Blend gently with the source rather than applying a beauty/skin filter.
                val sourceR = sourceRForColor
                val sourceG = sourceGForColor
                val sourceB = sourceBForColor
                if (skinColor) {
                    val sourceLuma = (54 * sourceR + 183 * sourceG + 19 * sourceB + 128) shr 8
                    val outputLuma = (54 * r + 183 * g + 19 * b + 128) shr 8
                    if (outputLuma > sourceLuma + 12) {
                        val blend = 0.42f
                        r = (r * (1f - blend) + sourceR * blend).roundToInt().coerceIn(0, 255)
                        g = (g * (1f - blend) + sourceG * blend).roundToInt().coerceIn(0, 255)
                        b = (b * (1f - blend) + sourceB * blend).roundToInt().coerceIn(0, 255)
                    }
                }
                if (monochromeOutput) {
                    // Enforce neutral grayscale after all tone and highlight operations.
                    val gray = (54 * r + 183 * g + 19 * b + 128) shr 8
                    r = gray
                    g = gray
                    b = gray
                }
                    outputTile[rowOffset + x] = Color.argb(alpha, r, g, b)
                }
            }
            output.setPixels(outputTile, 0, source.width, 0, tileTop, source.width, tileRows)
            val fraction = (tileTop + tileRows).toFloat() / source.height.coerceAtLeast(1)
            onProgress(0.52f + fraction * 0.43f, profileStage)
        }
        // Skip the extra full-resolution sharpening pass. It doubled pixel
        // traversal time on large phone photos and could exaggerate halos.
        onProgress(0.99f, "Finalizing image")
        return output
    }

    /**
     * Luminance-only, edge-masked output sharpening after color/tone work.
     * Flat areas are protected to avoid amplifying noise; portrait strength is lower.
     */
    private fun applyDetailPass(bitmap: Bitmap, portrait: Boolean) {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 3 || height < 3) return

        val strength = if (portrait) 0.30f else 0.46f
        val threshold = if (portrait) 7f else 5f
        val outRow = IntArray(width)
        val previous = IntArray(width)
        val current = IntArray(width)
        val next = IntArray(width)
        val previousLuma = FloatArray(width)
        val currentLuma = FloatArray(width)
        val nextLuma = FloatArray(width)

        fun fillLuma(pixels: IntArray, values: FloatArray) {
            for (x in 0 until width) {
                val p = pixels[x]
                values[x] = (54 * Color.red(p) + 183 * Color.green(p) +
                    19 * Color.blue(p)) / 256f
            }
        }

        bitmap.getPixels(previous, 0, width, 0, 0, width, 1)
        bitmap.getPixels(current, 0, width, 0, 1, width, 1)
        fillLuma(previous, previousLuma)
        fillLuma(current, currentLuma)

        for (y in 1 until height - 1) {
            bitmap.getPixels(next, 0, width, 0, y + 1, width, 1)
            fillLuma(next, nextLuma)

            for (x in 1 until width - 1) {
                val center = current[x]
                val lum = currentLuma[x]
                val blur = (previousLuma[x - 1] + 2f * previousLuma[x] +
                    previousLuma[x + 1] + 2f * currentLuma[x - 1] + 4f * lum +
                    2f * currentLuma[x + 1] + nextLuma[x - 1] +
                    2f * nextLuma[x] + nextLuma[x + 1]) * 0.0625f

                val highPass = lum - blur
                val edge = max(abs(lum - currentLuma[x - 1]),
                    abs(lum - currentLuma[x + 1])) +
                    max(abs(lum - previousLuma[x]), abs(lum - nextLuma[x]))

                // Preserve recognizable portrait appearance by reducing sharpening
                // on likely skin while retaining detail on hair and clothing.
                val skinPixel = portrait && isLikelySkin(
                    Color.red(center), Color.green(center), Color.blue(center)
                )
                val pixelStrength = if (skinPixel) strength * 0.30f else strength
                val pixelThreshold = if (skinPixel) threshold + 3f else threshold
                val mask = ((edge - pixelThreshold) / 28f).coerceIn(0f, 1f)
                val detailMagnitude = (abs(highPass) - 1.5f).coerceAtLeast(0f)
                val signedDetail = if (highPass >= 0f) detailMagnitude else -detailMagnitude
                val delta = (signedDetail * pixelStrength * mask).coerceIn(-9f, 9f)

                outRow[x] = if (abs(delta) > 0.15f) {
                    Color.argb(
                        Color.alpha(center),
                        (Color.red(center) + delta).roundToInt().coerceIn(0, 255),
                        (Color.green(center) + delta).roundToInt().coerceIn(0, 255),
                        (Color.blue(center) + delta).roundToInt().coerceIn(0, 255)
                    )
                } else center
            }

            outRow[0] = current[0]
            outRow[width - 1] = current[width - 1]
            bitmap.setPixels(outRow, 0, width, 0, y, width, 1)

            System.arraycopy(current, 0, previous, 0, width)
            System.arraycopy(next, 0, current, 0, width)
            System.arraycopy(currentLuma, 0, previousLuma, 0, width)
            System.arraycopy(nextLuma, 0, currentLuma, 0, width)
        }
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
        value = (value + midtoneShape * 0.012f).coerceIn(0f, 1f)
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
