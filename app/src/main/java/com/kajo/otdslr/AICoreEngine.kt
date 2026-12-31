package com.kajo.otdslr

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException

/**
 * Android-facing execution adapter for the Rust-owned AI Core pipeline.
 * Rust determines stage order; Kotlin dispatches Android/ML-backed stages.
 */
object AICoreEngine {
    const val ENGINE_VERSION = "2.2-rust-bokeh"

    data class Result(
        val bitmap: Bitmap,
        val selectedLook: String,
        val sceneDecision: SceneDecision?,
        val computeReport: ComputeAI.Analysis,
        val denoiseReport: AdaptiveDenoiseEngine.Report,
        val qualityReport: ComputeAI.QualityReport,
        val naturalBokehApplied: Boolean
    )

    suspend fun process(
        context: Context,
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
        var bokehApplied = false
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
                            onProgress(0.15f + progress * 0.25f, message)
                        } ?: AdaptiveDenoiseEngine.process(
                            source = source,
                            strength = decision.denoiseStrength,
                            detailRecovery = decision.detailRecovery
                        ) { progress, message ->
                            onProgress(0.15f + progress * 0.25f, message)
                        }
                        denoisedBitmap = denoised.bitmap
                        denoiseReport = denoised.report
                    }
                    2 -> {
                        onProgress(0.42f, "Rust pipeline: image development")
                        val input = denoisedBitmap ?: source
                        outputBitmap = ImageEnhancer.enhance(
                            input, decision.selectedLook, prompt
                        ) { progress, message ->
                            onProgress(0.42f + progress * 0.34f, message)
                        }
                    }
                    4 -> {
                        onProgress(0.77f, "Compute AI: natural depth rendering")
                        val input = outputBitmap
                            ?: error("Bokeh stage requested before image development")
                        val bokeh = try {
                            NaturalBokehEngine.process(context.applicationContext, input)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: OutOfMemoryError) {
                            null
                        } catch (_: Exception) {
                            null
                        }
                        if (bokeh != null) {
                            outputBitmap = bokeh.bitmap
                            bokehApplied = bokeh.report.applied
                            if (input !== source && input !== denoisedBitmap && !input.isRecycled) {
                                input.recycle()
                            }
                        }
                        onProgress(0.90f, if (bokehApplied) {
                            "Natural Bokeh: depth-aware rendering complete"
                        } else {
                            "Natural Bokeh: no reliable subject depth; original detail preserved"
                        })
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
                qualityReport = finalQualityReport,
                naturalBokehApplied = bokehApplied
            )
        } finally {
            denoisedBitmap?.let { if (!it.isRecycled) it.recycle() }
            if (!outputTransferred) outputBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }
}
