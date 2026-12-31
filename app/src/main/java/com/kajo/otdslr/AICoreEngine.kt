package com.kajo.otdslr

import android.graphics.Bitmap

/**
 * OTDSLR AI Core Engine.
 *
 * Single orchestration entry point for automatic photo development. Specialized
 * engines remain isolated modules and are called in a controlled pipeline:
 * optional semantic scene routing -> adaptive denoise -> tonal/color renderer.
 *
 * The current pipeline is on-device and hybrid: ML Kit scene labels can guide
 * profile selection, while image adjustments are deterministic heuristics.
 * It is not represented as one monolithic neural network.
 */
object AICoreEngine {
    const val ENGINE_VERSION = "1.0"

    data class Result(
        val bitmap: Bitmap,
        val selectedLook: String,
        val sceneDecision: SceneDecision?,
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

        onProgress(0.05f, "AI Core: analyzing image")
        val sceneDecision = if (autoMode) {
            PhotoSceneAnalyzer.analyze(source)
        } else null
        val selectedLook = sceneDecision?.look ?: requestedLook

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
                sceneDecision = sceneDecision,
                denoiseReport = denoised.report
            )
        } finally {
            if (!denoised.bitmap.isRecycled) denoised.bitmap.recycle()
        }
    }
}
