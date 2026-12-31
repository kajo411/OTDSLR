package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean,
    val subjectRelightApplied: Boolean = false,
    val denoiseReport: AdaptiveDenoiseEngine.Report? = null,
    val selectedLook: String = "",
    val qualityReport: ComputeAI.QualityReport? = null
)

/**
 * Compatibility facade for the editor UI. All automatic image processing is
 * delegated to the single Compute AI-controlled Core Engine.
 */
object LocalPhotoEditor {
    suspend fun edit(
        source: Bitmap,
        look: String,
        prompt: String = "",
        autoMode: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PhotoEditResult {
        val result = AICoreEngine.process(
            source = source,
            requestedLook = look,
            prompt = prompt,
            autoMode = autoMode,
            onProgress = onProgress
        )
        return PhotoEditResult(
            bitmap = result.bitmap,
            personBokehApplied = false,
            subjectRelightApplied = false,
            denoiseReport = result.denoiseReport,
            selectedLook = result.selectedLook,
            qualityReport = result.qualityReport
        )
    }
}
