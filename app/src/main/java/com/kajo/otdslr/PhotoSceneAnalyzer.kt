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
    val engine: String = "LOCAL AUTO"
)

/**
 * On-device scene routing. ML Kit labels guide profile selection; luminance
 * and chroma sampling distinguish low-light and monochrome source photos.
 * Pixel rendering remains local and deterministic.
 */
object PhotoSceneAnalyzer {
    private data class Signals(
        val labels: Set<String>,
        val averageLuminance: Float,
        val averageChroma: Float
    )

    suspend fun analyze(bitmap: Bitmap): SceneDecision {
        val signals = analyzeSignals(bitmap)
        val labels = signals.labels
        val lowLight = signals.averageLuminance < 0.24f
        // Monochrome is never selected automatically; it is a manual user action.
        val portrait = labels.any { it in setOf(
            "person", "face", "human", "people", "portrait", "selfie",
            "head", "man", "woman", "boy", "girl", "child", "beard"
        ) }
        val landscape = labels.any {
            it in setOf(
                "landscape", "mountain", "mountains", "sky", "nature",
                "plant", "tree", "forest", "water", "beach", "outdoor",
                "building", "architecture"
            )
        }

        val look = when {
            // Subject identity takes priority over scene brightness: a dark
            // portrait remains a portrait rather than being routed to a night look.
            portrait && signals.averageLuminance > 0.66f -> "NIKON_Z9_RICH_TONE_PORTRAIT"
            portrait -> "NIKON_Z9_PORTRAIT"
            lowLight -> "LEICA_NIGHT"
            landscape && signals.averageChroma > 0.28f -> "NIKON_Z9_LANDSCAPE"
            landscape -> "HASSELBLAD_LANDSCAPE"
            signals.averageChroma > 0.31f -> "NIKON_Z9_STANDARD"
            signals.averageChroma in 0.13f..0.31f -> "HASSELBLAD_NATURAL_COLOR"
            else -> "LEICA_CAMERA_NATURAL"
        }
        val profileDescription = when (look) {
            "NIKON_Z9_RICH_TONE_PORTRAIT" -> "Nikon Z9-inspired Rich Tone Portrait selected for a bright portrait; complexion highlights are protected."
            "NIKON_Z9_PORTRAIT" -> "Nikon Z9-inspired Portrait selected for natural skin color and gentle tonal separation."
            "LEICA_NIGHT" -> "Leica-inspired night rendering selected for low-light tones and careful highlight handling."
            "NIKON_Z9_LANDSCAPE" -> "Nikon Z9-inspired Landscape selected for a vivid outdoor scene with defined greens and blues."
            "HASSELBLAD_LANDSCAPE" -> "Hasselblad-inspired Landscape selected for a calmer outdoor palette and tonal depth."
            "NIKON_Z9_STANDARD" -> "Nikon Z9-inspired Standard selected to give a vivid general scene balanced color and contrast."
            "HASSELBLAD_NATURAL_COLOR" -> "Hasselblad-inspired Natural Color selected for refined, moderate-chroma color and tonal depth."
            else -> "Leica-inspired Natural selected for a restrained, low-chroma scene with smooth tonal transitions."
        }
        val sceneLight = when {
            lowLight -> "Low-light"
            signals.averageLuminance > 0.78f -> "Bright"
            else -> "Natural-light"
        }
        val sceneType = when {
            portrait -> "portrait"
            landscape -> "landscape or outdoor scene"
            else -> "general scene"
        }

        return SceneDecision(
            scene = "$sceneLight $sceneType",
            look = look,
            reason = profileDescription,
            aiPowered = true,
            prompt = "$profileDescription Apply one profile only; preserve the original scene and subject.",
            engine = "ON-DEVICE ML"
        )
    }

    private suspend fun analyzeSignals(bitmap: Bitmap): Signals {
        val labels = detectLabels(bitmap)
        val sampleW = minOf(72, bitmap.width)
        val sampleH = minOf(72, bitmap.height)
        val sample = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, true)
        var luminance = 0.0
        var chroma = 0.0
        val row = IntArray(sampleW)
        for (y in 0 until sampleH) {
            sample.getPixels(row, 0, sampleW, 0, y, sampleW, 1)
            for (pixel in row) {
                val r = Color.red(pixel).toFloat() / 255f
                val g = Color.green(pixel).toFloat() / 255f
                val b = Color.blue(pixel).toFloat() / 255f
                luminance += 0.2126 * r + 0.7152 * g + 0.0722 * b
                chroma += maxOf(r, g, b) - minOf(r, g, b)
            }
        }
        sample.recycle()
        val count = (sampleW * sampleH).coerceAtLeast(1)
        return Signals(labels, (luminance / count).toFloat(), (chroma / count).toFloat())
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
                    val found = results.map { it.text.lowercase() }.toSet()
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
}
