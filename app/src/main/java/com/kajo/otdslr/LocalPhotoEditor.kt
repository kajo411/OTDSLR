package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean,
    val subjectRelightApplied: Boolean = false
)

/**
 * Edit-only pipeline. Camera looks and image enhancement are isolated from
 * Relight; every edit starts from the untouched source photo.
 */
object LocalPhotoEditor {
    suspend fun edit(
        source: Bitmap,
        look: String,
        prompt: String = "",
        autoMode: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PhotoEditResult {
        onProgress(0.18f, "Preparing camera look")
        val enhanced = ImageEnhancer.enhance(source, look, prompt, onProgress)
        return PhotoEditResult(
            bitmap = enhanced,
            personBokehApplied = false,
            subjectRelightApplied = false
        )
    }
}
