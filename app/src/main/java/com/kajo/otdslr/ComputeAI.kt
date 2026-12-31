package com.kajo.otdslr

import android.graphics.Bitmap
import kotlin.math.abs

/**
 * Compute AI is the single decision-making layer for OTDSLR.
 *
 * It inspects a photo, diagnoses tonal/color risks, creates one processing plan,
 * and evaluates the rendered result. Image algorithms remain focused tools;
 * they are not independent agents and never make competing workflow decisions.
 *
 * Current analysis is explainable on-device computer vision + image statistics,
 * not a trained general-purpose reasoning model.
 */
object ComputeAI {
    const val VERSION = "2.1"

    data class Analysis(
        val scene: SceneDecision?,
        val selectedLook: String,
        val exposureRisk: String,
        val highlightRisk: String,
        val colorRisk: String,
        val denoisePriority: String,
        val denoiseStrength: Float,
        val detailRecovery: Float,
        val adaptiveExposureGain: Float,
        val adaptiveContrast: Float,
        val adaptiveSaturation: Float,
        val shadowLift: Float,
        val highlightCompression: Float,
        val tuneParameters: Map<String, Float>,
        val executionPlan: List<String>,
        val availableCapabilities: List<String>,
        val reasoning: List<String>,
        val rustAccelerated: Boolean
    )

    data class QualityReport(
        val sourceMeanLuma: Float,
        val resultMeanLuma: Float,
        val sourceChroma: Float,
        val resultChroma: Float,
        val sourceClippedRatio: Float,
        val resultClippedRatio: Float,
        val warnings: List<String>,
        val passedBasicChecks: Boolean,
        val rustAccelerated: Boolean
    )

    /**
     * Single analysis pass that coordinates all automatic decisions before
     * AICoreEngine invokes the selected processing modules.
     */
    suspend fun analyze(
        source: Bitmap,
        requestedLook: String,
        autoMode: Boolean
    ): Analysis {
        require(!source.isRecycled) { "Source bitmap has been recycled" }

        val scene = if (autoMode) PhotoSceneAnalyzer.analyze(source) else null
        val tune = SnapseedAutoTuneEngine.analyze(source)
        val develop = AdaptiveDevelopEngine.analyze(source)
        val imageSignals = RustCoreBridge.measure(source)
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
        val lowLight = scene?.scene?.contains("Low-light", ignoreCase = true) == true
        val portrait = scene?.scene?.contains("portrait", ignoreCase = true) == true
        val denoisePriority = if (lowLight || imageSignals.meanLuma < 0.18f) "ELEVATED" else "ADAPTIVE"
        val denoiseStrength = if (denoisePriority == "ELEVATED") 1f else 0.82f
        val detailRecovery = if (portrait) 0.84f else 0.72f

        val execution = buildList {
            add("Rust Core: image-signal analysis")
            add("Compute AI: scene, exposure, highlight and color diagnosis")
            add("NeuralDenoiseEngine: NAFNet inference when model is installed; adaptive fallback otherwise")
            add("ImageEnhancer: camera look + adaptive development + auto tone")
            add("NaturalBokehEngine: automatic monocular depth estimation + depth-aware background defocus")
            if (autoMode) add("PhotoSceneAnalyzer: semantic scene classification")
        }

        val capabilities = buildList {
            add("Exposure and dynamic-range intelligence")
            add("Color science and skin-tone-aware rendering")
            add("Scene and subject understanding")
            add("Neural smartphone-image denoising with adaptive luminance/chroma fallback")
            add("Local tone and highlight/shadow development")
            add("Automatic depth-aware natural bokeh with conservative subject/detail protection")
            add("Subject-aware relighting")
            add("Export upscaling and detail finishing")
            add("Final image quality evaluation")
        }

        val reasons = buildList {
            add("Compute AI $VERSION created one coordinated processing plan.")
            add("Selected look: $look")
            add("Exposure assessment: $exposureRisk")
            add("Highlight protection: $highlightRisk")
            add("Color assessment: $colorRisk")
            add("Noise strategy: $denoisePriority")
            add(if (imageSignals.usedRust) "Rust native acceleration: active" else "Rust native acceleration: fallback mode")
            add("Neural backend: ${NeuralDenoiseEngine.status()}")
            if (portrait) add("Portrait scene detected; automatic depth-aware background separation is evaluated during development.")
            add("Natural Bokeh runs automatically after image development and skips uncertain depth maps.")
            scene?.reason?.takeIf { it.isNotBlank() }?.let { add(it) }
            add("Specialist modules are processing tools controlled by Compute AI, not separate AI agents.")
        }

        return Analysis(
            scene = scene,
            selectedLook = look,
            exposureRisk = exposureRisk,
            highlightRisk = highlightRisk,
            colorRisk = colorRisk,
            denoisePriority = denoisePriority,
            denoiseStrength = denoiseStrength,
            detailRecovery = detailRecovery,
            adaptiveExposureGain = develop.exposureGain,
            adaptiveContrast = develop.contrastScale,
            adaptiveSaturation = develop.saturationScale,
            shadowLift = develop.shadowLift,
            highlightCompression = develop.highlightCompression,
            tuneParameters = tune.parameters,
            executionPlan = execution,
            availableCapabilities = capabilities,
            reasoning = reasons,
            rustAccelerated = imageSignals.usedRust
        )
    }

    /**
     * Lightweight post-render sanity check. It reports measurable changes;
     * it does not claim perceptual quality or silently alter the user's image.
     */
    fun evaluate(source: Bitmap, result: Bitmap): QualityReport {
        require(!source.isRecycled && !result.isRecycled) {
            "Cannot evaluate a recycled bitmap"
        }
        val before = RustCoreBridge.measure(source)
        val after = RustCoreBridge.measure(result)
        val warnings = buildList {
            if (after.clippedRatio > before.clippedRatio + 0.035f) {
                add("Highlight/shadow clipping increased noticeably.")
            }
            if (abs(after.meanLuma - before.meanLuma) > 0.22f) {
                add("Overall brightness changed substantially; review the result.")
            }
            if (abs(after.meanChroma - before.meanChroma) > 0.20f) {
                add("Color intensity changed substantially; review skin and neutral areas.")
            }
        }
        return QualityReport(
            sourceMeanLuma = before.meanLuma,
            resultMeanLuma = after.meanLuma,
            sourceChroma = before.meanChroma,
            resultChroma = after.meanChroma,
            sourceClippedRatio = before.clippedRatio,
            resultClippedRatio = after.clippedRatio,
            warnings = warnings,
            passedBasicChecks = warnings.isEmpty(),
            rustAccelerated = before.usedRust && after.usedRust
        )
    }

}
