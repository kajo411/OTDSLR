package com.kajo.otdslr

import android.graphics.Bitmap

/**
 * Quota-free photo pipeline. All processing runs on the Android device.
 *
 * The current pipeline applies a restrained camera-inspired color grade and
 * attempts person-aware background softening. It does not use generative AI.
 */
object LocalPhotoEditor {
    fun edit(source: Bitmap, look: String): Bitmap {
        val result = ImageEnhancer.enhance(source, look)
        // Segmentation is an optional enhancement: if the local model is not
        // ready or cannot confidently detect a person, keep the color edit.
        runCatching { PortraitBokeh.applyInPlace(result, strength = 0.38f) }
        return result
    }
}