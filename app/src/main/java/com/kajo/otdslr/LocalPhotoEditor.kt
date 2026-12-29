package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean
)

/**
 * Conservative local photo pipeline.
 *
 * Preserve the original captured detail and avoid synthetic blur halos.
 * Camera-inspired rendering is limited to subtle color/tone adjustments;
 * it is not a sensor, lens, RAW, depth, or generative reconstruction.
 */
object LocalPhotoEditor {
    fun edit(source: Bitmap, look: String, prompt: String = ""): PhotoEditResult {
        // Do not run selfie segmentation automatically: uncertain masks can
        // create blurred edges, ghosting, and artificial shadows on real photos.
        val result = ImageEnhancer.enhance(source, look, prompt)
        return PhotoEditResult(
            bitmap = result,
            personBokehApplied = false
        )
    }
}
