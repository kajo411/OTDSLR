package com.kajo.otdslr

import android.graphics.Bitmap

/**
 * OTDSLR AI Core Engine.
 * One orchestration entry point backed by specialist processing modules and
 * Arka AI Thinker, an explainable on-device decision layer.
 */
object AICoreEngine {
    const val ENGINE_VERSION = "1.1"

    data class Result(
        val bitmap: Bitmap,
        val selectedLook: String,
        val sceneDecision: SceneDecision?,
        val thinkerReport: ArkaAIThinker.Thought,
        val denoiseReport: AdaptiveDenoiseEngine.Report
    )

    suspend fun process(
        source: Bitmap,
        requestedLook: String,
        prompt: String = "",
        autoMode: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result {
        require(!source.isRecycled) { "Source bitmap has been recycled" }

        onProgress(0.05f, "Arka AI Thinker: analyzing image")
        val thought = ArkaAIThinker.think(source, requestedLook, autoMode)
        val selectedLook = thought.selectedLook

        onProgress(0.16f, "AI Core: adaptive noise analysis")
        val denoised = AdaptiveDenoiseEngine.process(source) { progress, message ->
            onProgress(0.16f + progress * 0.34f, message)
        }

        return try {
            onProgress(0.52f, "AI Core: developing image")
            val rendered = ImageEnhancer.enhance(
                denoised.bitmap,
                selectedLook,
                prompt
            ) { progress, message ->
                onProgress(0.52f + progress * 0.48f, message)
            }
            Result(
                bitmap = rendered,
                selectedLook = selectedLook,
                sceneDecision = thought.scene,
                thinkerReport = thought,
                denoiseReport = denoised.report
            )
        } finally {
            if (!denoised.bitmap.isRecycled) denoised.bitmap.recycle()
        }
    }
}
