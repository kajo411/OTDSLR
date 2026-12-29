package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean
)

/**
 * Conservative local photo pipeline.
 * Avoids synthetic blur and forwards real processing-stage progress to the UI.
 */
object LocalPhotoEditor {
    fun edit(
        source: Bitmap,
        look: String,
        prompt: String = "",
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PhotoEditResult {
        // Do not run selfie segmentation automatically: uncertain masks can
        // create blurred edges, ghosting, and artificial shadows on real photos.
        val result = ImageEnhancer.enhance(source, look, prompt, onProgress)
        return PhotoEditResult(
            bitmap = result,
            personBokehApplied = false
        )
    }
}
