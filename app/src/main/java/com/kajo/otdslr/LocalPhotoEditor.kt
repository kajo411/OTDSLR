package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean,
    val subjectRelightApplied: Boolean = false
)

/**
 * One-tap local photo pipeline.
 * Auto-relights detected people without adding blur or another user step.
 */
object LocalPhotoEditor {
    suspend fun edit(
        source: Bitmap,
        look: String,
        prompt: String = "",
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PhotoEditResult {
        val result = ImageEnhancer.enhance(source, look, prompt, onProgress)
        if (look.uppercase() != "LEICA_PORTRAIT") {
            return PhotoEditResult(result, personBokehApplied = false)
        }

        onProgress(0.955f, "Balancing subject light and bright background")
        val relit = runCatching { SubjectRelight.apply(source, result) }.getOrNull()
        return if (relit != null) {
            PhotoEditResult(
                bitmap = relit,
                personBokehApplied = false,
                subjectRelightApplied = true
            )
        } else {
            // Segmentation can fail on unusual images; keep the reliable base edit.
            PhotoEditResult(result, personBokehApplied = false)
        }
    }
}
