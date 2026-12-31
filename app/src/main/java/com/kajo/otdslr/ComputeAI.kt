package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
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
    const val VERSION = "2.0"

    data class Analysis(
        val scene: SceneDecision?,
        val selectedLook: String,
        val exposureRisk: String,
        val highlightRisk: String,
        val colorRisk: String,
        val denoisePriority: String,
        val adaptiveExposureGain: Float,
        val adaptiveContrast: Float,
        val adaptiveSaturation: Float,
        val shadowLift: Float,
        val highlightCompression: Float,
        val tuneParameters: Map<String, Float>,
        val executionPlan: List<String>,
        val availableCapabilities: List<String>,
        val reasoning: List<String>
    )

    data class QualityReport(
        val sourceMeanLuma: Float,
        val resultMeanLuma: Float,
        val sourceChroma: Float,
        val resultChroma: Float,
        val sourceClippedRatio: Float,
        val resultClippedRatio: Float,
        val warnings: List<String>,
        val passedBasicChecks: Boolean
    )

    private data class ImageSignals(
        val meanLuma: Float,
        val meanChroma: Float,
        val clippedRatio: Float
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
        val denoisePriority = if (lowLight) "ELEVATED" else "ADAPTIVE"

        val execution = buildList {
            add("Compute AI: scene, exposure, highlight and color diagnosis")
            add("AdaptiveDenoiseEngine: edge-aware noise reduction")
            add("ImageEnhancer: camera look + adaptive development + auto tone")
            if (autoMode) add("PhotoSceneAnalyzer: semantic scene classification")
        }

        val capabilities = buildList {
            add("Exposure and dynamic-range intelligence")
            add("Color science and skin-tone-aware rendering")
            add("Scene and subject understanding")
            add("Adaptive luminance/chroma denoising")
            add("Local tone and highlight/shadow development")
            add("Portrait segmentation and background bokeh")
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
            if (portrait) add("Portrait scene detected; subject-aware tools are available when explicitly requested.")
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
            adaptiveExposureGain = develop.exposureGain,
            adaptiveContrast = develop.contrastScale,
            adaptiveSaturation = develop.saturationScale,
            shadowLift = develop.shadowLift,
            highlightCompression = develop.highlightCompression,
            tuneParameters = tune.parameters,
            executionPlan = execution,
            availableCapabilities = capabilities,
            reasoning = reasons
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
        val before = measure(source)
        val after = measure(result)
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
            passedBasicChecks = warnings.isEmpty()
        )
    }

    private fun measure(bitmap: Bitmap): ImageSignals {
        val maxSide = 128
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        val sample = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap

        var lumaSum = 0.0
        var chromaSum = 0.0
        var clipped = 0
        var count = 0
        val row = IntArray(sample.width)
        try {
            for (y in 0 until sample.height) {
                sample.getPixels(row, 0, sample.width, 0, y, sample.width, 1)
                for (pixel in row) {
                    val r = Color.red(pixel) / 255f
                    val g = Color.green(pixel) / 255f
                    val b = Color.blue(pixel) / 255f
                    val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                    lumaSum += luma
                    chromaSum += maxOf(r, g, b) - minOf(r, g, b)
                    if (luma < 0.015f || luma > 0.985f) clipped++
                    count++
                }
            }
        } finally {
            if (sample !== bitmap && !sample.isRecycled) sample.recycle()
        }
        val safeCount = count.coerceAtLeast(1)
        return ImageSignals(
            meanLuma = (lumaSum / safeCount).toFloat(),
            meanChroma = (chromaSum / safeCount).toFloat(),
            clippedRatio = clipped.toFloat() / safeCount
        )
    }
}
