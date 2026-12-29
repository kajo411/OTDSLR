package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max

data class SceneDecision(
    val scene: String,
    val look: String,
    val reason: String,
    val aiPowered: Boolean,
    val prompt: String = "",
    val engine: String = "LOCAL AUTO"
)

/**
 * Fast, deterministic scene summary. OTDSLR now uses one consistent
 * Leica-inspired rendering; no remote service, model startup, or labeler wait.
 */
object PhotoSceneAnalyzer {
    suspend fun analyze(bitmap: Bitmap): SceneDecision {
        val sampleW = minOf(96, bitmap.width)
        val sampleH = minOf(96, bitmap.height)
        val sample = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, true)
        var luminance = 0.0
        val row = IntArray(sampleW)
        for (y in 0 until sampleH) {
            sample.getPixels(row, 0, sampleW, 0, y, sampleW, 1)
            for (pixel in row) {
                luminance += (0.2126 * Color.red(pixel) +
                    0.7152 * Color.green(pixel) + 0.0722 * Color.blue(pixel)) / 255.0
            }
        }
        if (sample !== bitmap) sample.recycle()
        val average = luminance / (sampleW * sampleH).coerceAtLeast(1)
        val scene = when {
            average < 0.24 -> "Low-light scene"
            average > 0.78 -> "Bright scene"
            else -> "Natural-light scene"
        }
        return SceneDecision(
            scene = scene,
            look = "LEICA",
            reason = "Automatic exposure and tonal balance with a restrained Leica-inspired color grade.",
            aiPowered = false,
            prompt = "Leica-inspired natural photographic grading",
            engine = "LOCAL AUTO"
        )
    }
}
