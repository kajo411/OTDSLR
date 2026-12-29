package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean
)

/**
 * Quota-free photo pipeline.
 *
 * ML Kit selfie segmentation is the actual on-device ML inference in this
 * pipeline. It creates a person mask for optional background softening.
 * Camera looks are a separate deterministic color grade; no generative
 * image model, depth-estimation model, or super-resolution model is used.
 */
object LocalPhotoEditor {
    fun edit(source: Bitmap, look: String, prompt: String = ""): PhotoEditResult {
        val result = ImageEnhancer.enhance(source, look, prompt)
        val bokehApplied = runCatching {
            PortraitBokeh.applyInPlace(result, strength = 0.38f)
        }.getOrDefault(false)
        return PhotoEditResult(
            bitmap = result,
            personBokehApplied = bokehApplied
        )
    }
}
