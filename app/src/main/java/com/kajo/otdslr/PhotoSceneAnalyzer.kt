package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class SceneDecision(
    val scene: String,
    val look: String,
    val reason: String,
    val aiPowered: Boolean,
    val prompt: String = "",
    val engine: String = "LOCAL AUTO",
    val noise: NoiseAnalysisEngine.Assessment? = null
)

/**
 * Local scene router. ML Kit labels provide semantic hints while a compact
 * exposure/chroma analysis prevents a single frame-average from deciding the look.
 * Rendering remains deterministic and on-device.
 */
object PhotoSceneAnalyzer {
    private data class Signals(
        val labels: Set<String>,
        val averageLuminance: Float,
        val averageChroma: Float,
        val shadowRatio: Float,
        val highlightRatio: Float,
        val tonalSpread: Float,
        val noise: NoiseAnalysisEngine.Assessment
    )

    suspend fun analyze(bitmap: Bitmap, preferredFamily: String? = null): SceneDecision {
        val signals = analyzeSignals(bitmap)
        val labels = signals.labels
        val lowLight = signals.averageLuminance < 0.23f ||
            (signals.shadowRatio > 0.58f && signals.highlightRatio < 0.10f)
        val portrait = labels.any { it in PORTRAIT_LABELS }
        val landscape = labels.any { it in LANDSCAPE_LABELS }
        val highContrast = signals.tonalSpread > 0.58f ||
            (signals.shadowRatio > 0.30f && signals.highlightRatio > 0.20f)
        val nearMonochrome = signals.averageChroma < 0.085f

        // AI can search the full profile library, or stay within a family chosen
        // by the user. Individual sub-profiles are never exposed as a submenu.
        val family = preferredFamily?.uppercase()
        val look = when (family) {
            "HASSELBLAD" -> when {
                nearMonochrome -> "HASSELBLAD_BW"
                portrait -> "HASSELBLAD_PORTRAIT"
                landscape -> "HASSELBLAD_LANDSCAPE"
                else -> "HASSELBLAD_NATURAL_COLOR"
            }
            "NIKON_Z9" -> when {
                nearMonochrome -> "NIKON_Z9_MONOCHROME"
                portrait && signals.highlightRatio > 0.16f -> "NIKON_Z9_RICH_TONE_PORTRAIT"
                portrait -> "NIKON_Z9_PORTRAIT"
                landscape -> "NIKON_Z9_LANDSCAPE"
                highContrast && signals.tonalSpread > 0.64f -> "NIKON_Z9_FLAT"
                signals.averageChroma > 0.36f -> "NIKON_Z9_VIVID"
                signals.averageChroma < 0.15f -> "NIKON_Z9_NEUTRAL"
                else -> "NIKON_Z9_STANDARD"
            }
            "LEICA" -> when {
                nearMonochrome && highContrast -> "LEICA_CAMERA_MONOCHROME_HC"
                nearMonochrome -> "LEICA_CAMERA_MONOCHROME"
                portrait && lowLight -> "LEICA_PORTRAIT"
                lowLight -> "LEICA_NIGHT"
                landscape -> "LEICA_LANDSCAPE"
                signals.averageChroma > 0.36f -> "LEICA_CAMERA_VIVID"
                signals.averageChroma < 0.20f -> "LEICA_CAMERA_NATURAL"
                else -> "LEICA_CAMERA_STANDARD"
            }
            else -> when {
                portrait && signals.highlightRatio > 0.16f ->
                    "NIKON_Z9_RICH_TONE_PORTRAIT"
                portrait && signals.averageChroma < 0.18f ->
                    "HASSELBLAD_PORTRAIT"
                portrait -> "NIKON_Z9_PORTRAIT"
                lowLight -> "LEICA_NIGHT"
                landscape && signals.averageChroma > 0.30f && !highContrast ->
                    "NIKON_Z9_LANDSCAPE"
                landscape -> "HASSELBLAD_LANDSCAPE"
                nearMonochrome && highContrast -> "LEICA_CAMERA_MONOCHROME_HC"
                nearMonochrome -> "HASSELBLAD_BW"
                highContrast && signals.tonalSpread > 0.64f -> "NIKON_Z9_FLAT"
                signals.averageChroma > 0.40f -> "LEICA_CAMERA_VIVID"
                signals.averageChroma > 0.32f -> "NIKON_Z9_STANDARD"
                signals.averageChroma < 0.13f -> "NIKON_Z9_NEUTRAL"
                signals.averageChroma < 0.20f -> "LEICA_CAMERA_NATURAL"
                else -> "HASSELBLAD_NATURAL_COLOR"
            }
        }

        val profileDescription = when (look) {
            "NIKON_Z9_RICH_TONE_PORTRAIT" ->
                "Nikon Z9-inspired Rich Tone Portrait selected; bright skin highlights receive extra protection."
            "NIKON_Z9_PORTRAIT", "HASSELBLAD_PORTRAIT" ->
                "A portrait profile selected for detected people, with restrained skin color and gentle tonal separation."
            "LEICA_PORTRAIT" ->
                "Leica-inspired Portrait selected for a low-light subject with restrained contrast and skin tones."
            "LEICA_NIGHT" ->
                "Leica-inspired Night selected for low-light tones and careful highlight handling."
            "NIKON_Z9_LANDSCAPE" ->
                "Nikon Z9-inspired Landscape selected for a vivid outdoor scene with defined greens and blues."
            "HASSELBLAD_LANDSCAPE" ->
                "Hasselblad-inspired Landscape selected for outdoor tonal depth and a controlled palette."
            "NIKON_Z9_STANDARD" ->
                "Nikon Z9-inspired Standard selected for balanced color and contrast in a vivid scene."
            "NIKON_Z9_NEUTRAL" ->
                "Nikon Z9-inspired Neutral selected for subdued color and a flexible natural finish."
            "NIKON_Z9_VIVID", "LEICA_CAMERA_VIVID" ->
                "A vivid camera profile selected because the scene can support stronger color without clipping highlights."
            "NIKON_Z9_FLAT" ->
                "Nikon Z9-inspired Flat selected to preserve tonal latitude in a high-contrast scene."
            "NIKON_Z9_MONOCHROME", "HASSELBLAD_BW", "LEICA_CAMERA_MONOCHROME", "LEICA_CAMERA_MONOCHROME_HC" ->
                "A monochrome profile selected for a naturally low-chroma scene, with contrast matched to its tonal range."
            "LEICA_CAMERA_STANDARD" ->
                "Leica-inspired Standard selected for balanced color and moderate contrast."
            "LEICA_CAMERA_NATURAL" ->
                "Leica-inspired Natural selected for restrained color and smooth tonal transitions."
            else ->
                "Hasselblad-inspired Natural Color selected for refined, moderate-chroma color and tonal depth."
        }

        val sceneLight = when {
            lowLight -> "Low-light"
            signals.highlightRatio > 0.22f -> "Bright/highlight-rich"
            signals.shadowRatio > 0.42f -> "Shadow-heavy"
            else -> "Natural-light"
        }
        val sceneType = when {
            portrait -> "portrait"
            landscape -> "landscape or outdoor scene"
            else -> "general scene"
        }

        val noiseSummary = "Noise assessment: ${signals.noise.level.name.lowercase()} " +
            "(luminance ${"%.3f".format(java.util.Locale.US, signals.noise.luminanceNoise)}, " +
            "chroma ${"%.3f".format(java.util.Locale.US, signals.noise.chromaNoise)}, " +
            "confidence ${"%.0f".format(java.util.Locale.US, signals.noise.confidence * 100f)}%)."

        return SceneDecision(
            scene = "$sceneLight $sceneType",
            look = look,
            reason = "$profileDescription $noiseSummary ${signals.noise.recommendation}",
            aiPowered = true,
            prompt = "$profileDescription ${signals.noise.recommendation} Preserve natural skin, highlight detail, and the original scene. Avoid excessive saturation and contrast.",
            engine = "ON-DEVICE ML + SCENE + NOISE ANALYSIS",
            noise = signals.noise
        )
    }

    private suspend fun analyzeSignals(bitmap: Bitmap): Signals {
        val labels = detectLabels(bitmap)
        val sampleW = minOf(96, bitmap.width)
        val sampleH = minOf(96, bitmap.height)
        val sample = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, true)
        var luminance = 0.0
        var chroma = 0.0
        var shadows = 0
        var highlights = 0
        val tonalValues = FloatArray(sampleW * sampleH)
        val row = IntArray(sampleW)
        var index = 0
        for (y in 0 until sampleH) {
            sample.getPixels(row, 0, sampleW, 0, y, sampleW, 1)
            for (pixel in row) {
                val r = Color.red(pixel).toFloat() / 255f
                val g = Color.green(pixel).toFloat() / 255f
                val b = Color.blue(pixel).toFloat() / 255f
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                luminance += luma
                chroma += maxOf(r, g, b) - minOf(r, g, b)
                if (luma < 0.20f) shadows++
                if (luma > 0.84f) highlights++
                tonalValues[index++] = luma
            }
        }
        sample.recycle()
        tonalValues.sort()
        val count = (sampleW * sampleH).coerceAtLeast(1)
        val p10 = tonalValues[(count * 0.10f).toInt().coerceIn(0, count - 1)]
        val p90 = tonalValues[(count * 0.90f).toInt().coerceIn(0, count - 1)]
        return Signals(
            labels = labels,
            averageLuminance = (luminance / count).toFloat(),
            averageChroma = (chroma / count).toFloat(),
            shadowRatio = shadows.toFloat() / count,
            highlightRatio = highlights.toFloat() / count,
            tonalSpread = p90 - p10,
            noise = NoiseAnalysisEngine.analyze(bitmap)
        )
    }

    private suspend fun detectLabels(bitmap: Bitmap): Set<String> =
        suspendCancellableCoroutine { continuation ->
            val maxSide = 384
            val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
            val sample = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bitmap

            val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            labeler.process(InputImage.fromBitmap(sample, 0))
                .addOnSuccessListener { results ->
                    val found = results
                        .filter { it.confidence >= 0.48f }
                        .map { it.text.lowercase() }
                        .toSet()
                    if (sample !== bitmap) sample.recycle()
                    labeler.close()
                    if (continuation.isActive) continuation.resume(found)
                }
                .addOnFailureListener {
                    if (sample !== bitmap) sample.recycle()
                    labeler.close()
                    if (continuation.isActive) continuation.resume(emptySet())
                }
            continuation.invokeOnCancellation {
                if (sample !== bitmap) sample.recycle()
                labeler.close()
            }
        }

    private val PORTRAIT_LABELS = setOf(
        "person", "face", "human", "people", "portrait", "selfie",
        "head", "man", "woman", "boy", "girl", "child", "beard"
    )
    private val LANDSCAPE_LABELS = setOf(
        "landscape", "mountain", "mountains", "sky", "nature",
        "plant", "tree", "forest", "water", "beach", "outdoor",
        "building", "architecture"
    )
}
