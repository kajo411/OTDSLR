package com.kajo.otdslr

import android.graphics.Bitmap

/**
 * The single execution pipeline for OTDSLR photo intelligence.
 * Compute AI owns analysis and decisions; processing modules are coordinated tools.
 */
object AICoreEngine {
    const val ENGINE_VERSION = "2.0"

    data class Result(
        val bitmap: Bitmap,
        val selectedLook: String,
        val sceneDecision: SceneDecision?,
        val computeReport: ComputeAI.Analysis,
        val denoiseReport: AdaptiveDenoiseEngine.Report,
        val qualityReport: ComputeAI.QualityReport
    )

    suspend fun process(
        source: Bitmap,
        requestedLook: String,
        prompt: String = "",
        autoMode: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result {
        require(!source.isRecycled) { "Source bitmap has been recycled" }

        onProgress(0.04f, "Compute AI: understanding image")
        val decision = ComputeAI.analyze(source, requestedLook, autoMode)

        onProgress(0.15f, "Compute AI: executing adaptive denoise")
        val denoised = AdaptiveDenoiseEngine.process(source) { progress, message ->
            onProgress(0.15f + progress * 0.32f, message)
        }

        var outputTransferred = false
        try {
            onProgress(0.49f, "Compute AI: developing image")
            val rendered = ImageEnhancer.enhance(
                denoised.bitmap,
                decision.selectedLook,
                prompt
            ) { progress, message ->
                onProgress(0.49f + progress * 0.43f, message)
            }

            try {
                onProgress(0.94f, "Compute AI: evaluating result")
                val quality = ComputeAI.evaluate(source, rendered)
                onProgress(1f, "Compute AI: processing complete")
                outputTransferred = true
                return Result(
                    bitmap = rendered,
                    selectedLook = decision.selectedLook,
                    sceneDecision = decision.scene,
                    computeReport = decision,
                    denoiseReport = denoised.report,
                    qualityReport = quality
                )
            } finally {
                if (!outputTransferred && !rendered.isRecycled) rendered.recycle()
            }
        } finally {
            if (!denoised.bitmap.isRecycled) denoised.bitmap.recycle()
        }
    }
}
