package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean,
    val subjectRelightApplied: Boolean = false,
    val denoiseReport: AdaptiveDenoiseEngine.Report? = null
)

/**
 * Edit-only pipeline. Every operation starts from the untouched source photo.
 * Denoise runs before tonal/color development so later contrast does not
 * amplify sensor chroma noise.
 */
object LocalPhotoEditor {
    suspend fun edit(
        source: Bitmap,
        look: String,
        prompt: String = "",
        autoMode: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PhotoEditResult {
        onProgress(0.18f, "Preparing image cleanup")
        val denoised = AdaptiveDenoiseEngine.process(source, onProgress)
        return try {
            val enhanced = ImageEnhancer.enhance(denoised.bitmap, look, prompt) { progress, message ->
                onProgress(0.30f + progress * 0.70f, message)
            }
            PhotoEditResult(
                bitmap = enhanced,
                personBokehApplied = false,
                subjectRelightApplied = false,
                denoiseReport = denoised.report
            )
        } finally {
            if (!denoised.bitmap.isRecycled) denoised.bitmap.recycle()
        }
    }
}
