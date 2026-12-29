package com.kajo.otdslr

import android.graphics.Bitmap

data class PhotoEditResult(
    val bitmap: Bitmap,
    val personBokehApplied: Boolean,
    val subjectRelightApplied: Boolean = false
)

/**
 * One-tap local photo pipeline.
 * Auto mode analyzes the subject and applies restrained fill light only when
 * segmentation confidence and measured underexposure/backlight justify it.
 * The camera-look grade is rendered after lighting so the final color profile
 * is preserved instead of being overwritten by the relight pass.
 */
object LocalPhotoEditor {
    suspend fun edit(
        source: Bitmap,
        look: String,
        prompt: String = "",
        autoMode: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PhotoEditResult {
        var relitBase: Bitmap? = null
        try {
            if (autoMode) {
                onProgress(0.10f, "Analyzing subject and ambient light")
                runCatching { SubjectRelight.prepare(source) }
                val settings = runCatching { SubjectRelight.autoSettings(source) }.getOrNull()
                if (settings?.shouldApply == true) {
                    onProgress(0.20f, "Balancing subject light")
                    relitBase = runCatching {
                        SubjectRelight.apply(
                            source = source,
                            ignoredEdited = source,
                            strength = settings.strength,
                            lightX = settings.lightX,
                            lightY = settings.lightY,
                            softness = settings.softness,
                            falloff = settings.falloff,
                            ambientBalance = settings.ambientBalance
                        )
                    }.getOrNull()
                }
            }

            // Preserve the existing portrait behavior for manually selected Portrait.
            if (!autoMode && look.uppercase() == "LEICA_PORTRAIT") {
                onProgress(0.955f, "Balancing subject light and bright background")
                relitBase = runCatching { SubjectRelight.apply(source, source) }.getOrNull()
            }

            val enhancementSource = relitBase ?: source
            val enhanced = ImageEnhancer.enhance(enhancementSource, look, prompt, onProgress)
            return PhotoEditResult(
                bitmap = enhanced,
                personBokehApplied = false,
                subjectRelightApplied = relitBase != null
            )
        } finally {
            relitBase?.takeIf { it !== source && !it.isRecycled }?.recycle()
        }
    }
}
