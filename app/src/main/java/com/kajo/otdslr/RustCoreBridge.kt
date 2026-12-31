package com.kajo.otdslr

import android.graphics.Bitmap
import kotlin.math.max

/** JNI boundary to the Rust numerical core. */
object RustCoreBridge {
    data class Signals(
        val meanLuma: Float,
        val meanChroma: Float,
        val clippedRatio: Float,
        val usedRust: Boolean
    )

    private val nativeLoaded: Boolean = try {
        System.loadLibrary("otdslr_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    private external fun nativeMeasure(pixels: IntArray): FloatArray
    private external fun nativePipelinePlan(lowLightPriority: Boolean): IntArray

    /**
     * Canonical Rust stage IDs:
     * 1 = adaptive denoise, 2 = image development, 4 = natural bokeh,
     * 3 = final quality evaluation.
     */
    fun pipelineStages(lowLightPriority: Boolean): IntArray {
        val expected = intArrayOf(1, 2, 4, 3)
        if (nativeLoaded) {
            try {
                val plan = nativePipelinePlan(lowLightPriority)
                if (plan.contentEquals(expected)) return plan
            } catch (_: UnsatisfiedLinkError) {
                // Keep editing available with the deterministic Kotlin plan.
            }
        }
        return expected
    }

    fun measure(bitmap: Bitmap): Signals {
        require(!bitmap.isRecycled) { "Cannot analyze a recycled bitmap" }
        val maxSide = 128
        val scale = minOf(1f, maxSide.toFloat() / max(bitmap.width, bitmap.height))
        val sample = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap
        try {
            val pixels = IntArray(sample.width * sample.height)
            sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)
            if (nativeLoaded) {
                try {
                    val values = nativeMeasure(pixels)
                    if (values.size >= 3) {
                        return Signals(values[0], values[1], values[2], usedRust = true)
                    }
                } catch (_: UnsatisfiedLinkError) {
                    // Fall through to Kotlin metrics.
                }
            }
            return measureKotlin(pixels)
        } finally {
            if (sample !== bitmap && !sample.isRecycled) sample.recycle()
        }
    }

    private fun measureKotlin(pixels: IntArray): Signals {
        if (pixels.isEmpty()) return Signals(0f, 0f, 0f, usedRust = false)
        var luma = 0.0
        var chroma = 0.0
        var clipped = 0
        for (pixel in pixels) {
            val r = android.graphics.Color.red(pixel) / 255f
            val g = android.graphics.Color.green(pixel) / 255f
            val b = android.graphics.Color.blue(pixel) / 255f
            val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
            luma += y
            chroma += maxOf(r, g, b) - minOf(r, g, b)
            if (y < 0.015f || y > 0.985f) clipped++
        }
        val count = pixels.size.toFloat()
        return Signals(
            (luma / count).toFloat(),
            (chroma / count).toFloat(),
            clipped / count,
            usedRust = false
        )
    }
}
