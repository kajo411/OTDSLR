package com.kajo.otdslr

import android.graphics.Bitmap

/**
 * Android-facing execution adapter for the Rust-owned AI Core pipeline.
 * Rust determines stage order; Kotlin dispatches stages requiring Android APIs.
 */
object AICoreEngine {
    const val ENGINE_VERSION = "2.1-rust"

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
        val stages = RustCoreBridge.pipelineStages(
            lowLightPriority = decision.denoisePriority == "ELEVATED"
        )

        var denoisedBitmap: Bitmap? = null
        var denoiseReport: AdaptiveDenoiseEngine.Report? = null
        var outputBitmap: Bitmap? = null
        var qualityReport: ComputeAI.QualityReport? = null
        var outputTransferred = false

        try {
            stages.forEachIndexed { index, stage ->
                when (stage) {
                    1 -> {
                        onProgress(0.15f, "Rust pipeline: adaptive denoise")
                        val denoised = NeuralDenoiseEngine.process(
                            source = source,
                            strength = decision.denoiseStrength
                        ) { progress, message ->
                            onProgress(0.15f + progress * 0.30f, message)
                        } ?: AdaptiveDenoiseEngine.process(
                            source = source,
                            strength = decision.denoiseStrength,
                            detailRecovery = decision.detailRecovery
                        ) { progress, message ->
                            onProgress(0.15f + progress * 0.30f, message)
                        }
                        denoisedBitmap = denoised.bitmap
                        denoiseReport = denoised.report
                    }
                    2 -> {
                        onProgress(0.47f, "Rust pipeline: image development")
                        val input = denoisedBitmap ?: source
                        outputBitmap = ImageEnhancer.enhance(
                            input,
                            decision.selectedLook,
                            prompt
                        ) { progress, message ->
                            onProgress(0.47f + progress * 0.42f, message)
                        }
                    }
                    3 -> {
                        onProgress(0.92f, "Rust pipeline: quality evaluation")
                        val output = outputBitmap
                            ?: error("Rust pipeline requested evaluation before development")
                        qualityReport = ComputeAI.evaluate(source, output)
                    }
                    else -> error("Unknown Rust AI Core pipeline stage: $stage")
                }
                onProgress(
                    0.92f + (index + 1).toFloat() / stages.size.coerceAtLeast(1) * 0.07f,
                    "Rust pipeline: stage ${index + 1}/${stages.size}"
                )
            }

            val finalBitmap = outputBitmap
                ?: error("Rust AI Core pipeline did not produce an output image")
            val finalDenoiseReport = denoiseReport
                ?: error("Rust AI Core pipeline did not produce a denoise report")
            val finalQualityReport = qualityReport
                ?: error("Rust AI Core pipeline did not evaluate the output")

            onProgress(1f, "Compute AI: processing complete")
            outputTransferred = true
            return Result(
                bitmap = finalBitmap,
                selectedLook = decision.selectedLook,
                sceneDecision = decision.scene,
                computeReport = decision,
                denoiseReport = finalDenoiseReport,
                qualityReport = finalQualityReport
            )
        } finally {
            denoisedBitmap?.let { if (!it.isRecycled) it.recycle() }
            if (!outputTransferred) {
                outputBitmap?.let { if (!it.isRecycled) it.recycle() }
            }
        }
    }
}
