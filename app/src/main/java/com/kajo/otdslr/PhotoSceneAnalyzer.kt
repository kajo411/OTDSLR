package com.kajo.otdslr

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class SceneDecision(
    val scene: String,
    val look: String,
    val reason: String,
    val aiPowered: Boolean,
    val prompt: String = "",
    val engine: String = "ON-DEVICE AI"
)

/**
 * Automatically selects a photographic rendering from the actual image.
 * Gemini Nano is preferred when available; bundled ML Kit image labeling is
 * the on-device fallback. Neither path uploads the user's photo.
 */
object PhotoSceneAnalyzer {
    suspend fun analyze(bitmap: Bitmap): SceneDecision = withContext(Dispatchers.IO) {
        analyzeWithGeminiNano(bitmap) ?: analyzeWithImageLabels(bitmap)
    }

    private suspend fun analyzeWithGeminiNano(bitmap: Bitmap): SceneDecision? = runCatching {
        val model = Generation.getClient()
        if (model.checkStatus() != FeatureStatus.AVAILABLE) return null

        val analysisBitmap = scaledForAnalysis(bitmap)
        val response = model.generateContent(
            generateContentRequest(
                ImagePart(analysisBitmap),
                TextPart(
                    """
                    Analyze this photograph for an automatic photographic edit.
                    Identify the main scene and choose exactly one best camera character:
                    SONY, CANON, LEICA, FUJIFILM, or AUTO.
                    Consider subject, composition, lighting, color, and mood.
                    Portraits may benefit from refined Leica or natural Canon rendering;
                    landscapes may benefit from organic Fujifilm rendering; difficult
                    light may benefit from Sony-like tonal retention. Do not choose
                    based on subject category alone. AUTO is valid when no distinct
                    character is clearly better.
                    Return exactly three lines:
                    SCENE: short scene name
                    LOOK: one allowed name
                    REASON: one short reason
                    """.trimIndent()
                )
            ) {
                temperature = 0.1f
                candidateCount = 1
                maxOutputTokens = 80
            }
        )
        val text = response.candidates.firstOrNull()?.text.orEmpty()
        val look = Regex("(?im)^LOOK\\s*:\\s*(SONY|CANON|LEICA|FUJIFILM|AUTO)\\b")
            .find(text)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
            ?: return null
        val scene = Regex("(?im)^SCENE\\s*:\\s*(.+)$")
            .find(text)?.groupValues?.get(1)?.trim()?.take(48).orEmpty().ifBlank { "Photo scene" }
        val reason = Regex("(?im)^REASON\\s*:\\s*(.+)$")
            .find(text)?.groupValues?.get(1)?.trim()?.take(120).orEmpty()
                .ifBlank { "Selected from the image's composition and lighting." }
        if (analysisBitmap !== bitmap) analysisBitmap.recycle()
        SceneDecision(scene, look, reason, true, AiPromptBuilder.build(look), "GEMINI NANO")
    }.getOrNull()

    private suspend fun analyzeWithImageLabels(bitmap: Bitmap): SceneDecision {
        val labels = runCatching {
            val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            try {
                Tasks.await(labeler.process(InputImage.fromBitmap(scaledForAnalysis(bitmap), 0)))
                    .sortedByDescending { it.confidence }
                    .take(8)
                    .map { it.text.lowercase(Locale.ROOT) }
            } finally {
                labeler.close()
            }
        }.getOrDefault(emptyList())

        val joined = labels.joinToString(" ")
        val look = when {
            listOf("mountain", "landscape", "forest", "beach", "sky", "nature", "plant", "waterfall")
                .any { it in joined } -> "FUJIFILM"
            listOf("person", "people", "face", "portrait", "human")
                .any { it in joined } -> "LEICA"
            listOf("food", "dish", "meal", "flower", "pet", "animal", "dog", "cat")
                .any { it in joined } -> "CANON"
            listOf("building", "architecture", "city", "street", "vehicle")
                .any { it in joined } -> "SONY"
            else -> "AUTO"
        }
        val scene = labels.take(3).joinToString(", ").ifBlank { "General scene" }
        val reason = if (labels.isEmpty()) {
            "Scene labels were inconclusive; using a restrained automatic look."
        } else {
            "On-device image labels: ${labels.take(4).joinToString(", ")}."
        }
        return SceneDecision(scene, look, reason, false, AiPromptBuilder.build(look), "ON-DEVICE AI")
    }

    private fun scaledForAnalysis(source: Bitmap): Bitmap {
        val maxSide = 768
        val largest = maxOf(source.width, source.height)
        if (largest <= maxSide) return source
        val ratio = maxSide.toFloat() / largest
        return Bitmap.createScaledBitmap(
            source,
            (source.width * ratio).toInt().coerceAtLeast(1),
            (source.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
