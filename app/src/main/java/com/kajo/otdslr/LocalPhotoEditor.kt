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
        try {
            // ML Kit runs locally. The segmenter declines uncertain masks so
            // landscapes and photos without a clear person stay unblurred.
            PortraitBokeh.applyInPlace(result, strength = 0.38f)
            return result
        } catch (error: Throwable) {
            if (!result.isRecycled) result.recycle()
            throw error
        }
    }
}