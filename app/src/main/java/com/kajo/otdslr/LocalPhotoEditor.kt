package com.kajo.otdslr

import android.content.Context
import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean,
    val subjectRelightApplied: Boolean = false,
    val denoiseReport: AdaptiveDenoiseEngine.Report? = null,
    val selectedLook: String = "",
    val qualityReport: ComputeAI.QualityReport? = null,
    val naturalBokehApplied: Boolean = false
)

/**
 * Compatibility facade. Compute AI owns all automatic decisions and stage order.
 */
object LocalPhotoEditor {
    suspend fun edit(
        context: Context,
        source: Bitmap,
        look: String,
        prompt: String = "",
        autoMode: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PhotoEditResult {
        val result = AICoreEngine.process(
            context = context.applicationContext,
            source = source,
            requestedLook = look,
            prompt = prompt,
            autoMode = autoMode,
            onProgress = onProgress
        )
        return PhotoEditResult(
            bitmap = result.bitmap,
            personBokehApplied = result.naturalBokehApplied,
            subjectRelightApplied = false,
            denoiseReport = result.denoiseReport,
            selectedLook = result.selectedLook,
            qualityReport = result.qualityReport,
            naturalBokehApplied = result.naturalBokehApplied
        )
    }
}
