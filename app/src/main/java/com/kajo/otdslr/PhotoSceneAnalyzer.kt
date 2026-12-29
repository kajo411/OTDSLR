package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class SceneDecision(
    val scene: String,
    val look: String,
    val reason: String,
    val aiPowered: Boolean,
    val prompt: String = "",
    val engine: String = "LOCAL AUTO"
)

/**
 * Lightweight on-device scene routing.
 * ML Kit is used only to decide whether a people/portrait grade is appropriate;
 * all pixel editing remains local and deterministic.
 */
object PhotoSceneAnalyzer {
    suspend fun analyze(bitmap: Bitmap): SceneDecision {
        val isPortrait = detectPeople(bitmap)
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
        val light = when {
            average < 0.24 -> "Low-light"
            average > 0.78 -> "Bright"
            else -> "Natural-light"
        }

        return if (isPortrait) {
            SceneDecision(
                scene = "$light portrait",
                look = "LEICA_PORTRAIT",
                reason = "Portrait tonal profile with restrained Leica-inspired color.",
                aiPowered = true,
                prompt = "Portrait profile: natural skin color, controlled highlights, gentle contrast, Leica-inspired rendering.",
                engine = "ON-DEVICE ML"
            )
        } else {
            SceneDecision(
                scene = "$light scene",
                look = "LEICA",
                reason = "Balanced tonal correction with a restrained Leica-inspired color grade.",
                aiPowered = true,
                prompt = "Natural photo profile with balanced light, tone and Leica-inspired color.",
                engine = "ON-DEVICE ML"
            )
        }
    }

    private suspend fun detectPeople(bitmap: Bitmap): Boolean =
        suspendCancellableCoroutine { continuation ->
            val maxSide = 512
            val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
            val sample = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bitmap

            val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            val task = labeler.process(InputImage.fromBitmap(sample, 0))
            task.addOnSuccessListener { labels ->
                val found = labels.any { label ->
                    label.text.equals("Person", ignoreCase = true) ||
                        label.text.equals("Face", ignoreCase = true) ||
                        label.text.equals("Human", ignoreCase = true)
                }
                if (sample !== bitmap) sample.recycle()
                labeler.close()
                if (continuation.isActive) continuation.resume(found)
            }.addOnFailureListener {
                if (sample !== bitmap) sample.recycle()
                labeler.close()
                if (continuation.isActive) continuation.resume(false)
            }
            continuation.invokeOnCancellation {
                if (sample !== bitmap) sample.recycle()
                labeler.close()
            }
        }
}
