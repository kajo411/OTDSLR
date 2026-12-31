package com.kajo.otdslr

import android.graphics.Bitmap

/**
 * Arka AI Thinker: a lightweight decision layer for the OTDSLR AI Core.
 *
 * It combines semantic scene understanding with tonal measurements and creates
 * an explainable processing plan. It coordinates existing specialists; it does
 * not copy or emulate a hosted language model or claim human-like reasoning.
 */
object ArkaAIThinker {
    data class Thought(
        val scene: SceneDecision?,
        val selectedLook: String,
        val exposureRisk: String,
        val highlightRisk: String,
        val colorRisk: String,
        val denoisePriority: String,
        val reasoning: List<String>
    )

    suspend fun think(
        source: Bitmap,
        requestedLook: String,
        autoMode: Boolean
    ): Thought {
        require(!source.isRecycled) { "Source bitmap has been recycled" }

        val scene = if (autoMode) PhotoSceneAnalyzer.analyze(source) else null
        val tune = SnapseedAutoTuneEngine.analyze(source)
        val look = scene?.look ?: requestedLook

        val exposureRisk = when {
            tune.exposureEv > 0.12f -> "UNDEREXPOSED"
            tune.exposureEv < -0.12f -> "OVEREXPOSED"
            else -> "BALANCED"
        }
        val highlightRisk = when {
            tune.highlightCompression >= 0.014f -> "HIGH"
            tune.highlightCompression >= 0.006f -> "MODERATE"
            else -> "LOW"
        }
        val colorRisk = when {
            tune.saturationScale < 0.97f -> "OVERSATURATED"
            tune.saturationScale > 1.03f -> "LOW_COLOR"
            else -> "BALANCED"
        }
        val denoisePriority = when {
            scene?.scene?.contains("Low-light", ignoreCase = true) == true -> "ELEVATED"
            else -> "ADAPTIVE"
        }

        val reasons = buildList {
            add("Selected look: $look")
            add("Exposure assessment: $exposureRisk")
            add("Highlight protection: $highlightRisk")
            add("Color assessment: $colorRisk")
            add("Noise strategy: $denoisePriority")
            scene?.reason?.takeIf { it.isNotBlank() }?.let { add(it) }
        }

        return Thought(
            scene = scene,
            selectedLook = look,
            exposureRisk = exposureRisk,
            highlightRisk = highlightRisk,
            colorRisk = colorRisk,
            denoisePriority = denoisePriority,
            reasoning = reasons
        )
    }
}
