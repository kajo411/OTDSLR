package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteOrder
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Automatic, local subject-aware exposure balancing.
 *
 * ML Kit supplies a soft foreground confidence mask. We use it only to lift
 * the detected person slightly and tame bright background areas; no blur,
 * cut-out, face reshaping, or synthetic detail is added.
 */
object SubjectRelight {
    private val cacheLock = Any()
    private var cachedSource = WeakReference<Bitmap>(null)
    private var cachedMask: MaskData? = null

    private data class MaskData(
        val width: Int,
        val height: Int,
        val values: FloatArray
    )

    suspend fun prepare(source: Bitmap) {
        val cached = synchronized(cacheLock) { cachedSource.get() === source && cachedMask != null }
        if (!cached) {
            val detected = detectPerson(source) ?: return
            synchronized(cacheLock) { cachedSource = WeakReference(source); cachedMask = detected }
        }
    }

    suspend fun apply(source: Bitmap, edited: Bitmap, strength: Float = 1f, maxSide: Int? = null): Bitmap? {
        val amount = strength.coerceIn(0f, 1f)
        if (amount <= 0f) return edited.copy(Bitmap.Config.ARGB_8888, true)
        prepare(source)
        val mask = synchronized(cacheLock) { if (cachedSource.get() === source) cachedMask else null } ?: return null
        if (mask.width < 2 || mask.height < 2) return null
        val scale = if (maxSide != null) minOf(1f, maxSide.toFloat() / maxOf(edited.width, edited.height)) else 1f
        val workingSource = if (scale < 1f) Bitmap.createScaledBitmap(source, (source.width * scale).roundToInt().coerceAtLeast(1), (source.height * scale).roundToInt().coerceAtLeast(1), true) else source
        val workingEdited = if (scale < 1f) Bitmap.createScaledBitmap(edited, (edited.width * scale).roundToInt().coerceAtLeast(1), (edited.height * scale).roundToInt().coerceAtLeast(1), true) else edited
        val output = Bitmap.createBitmap(workingEdited.width, workingEdited.height, Bitmap.Config.ARGB_8888)
        val sourceRow = IntArray(workingSource.width)
        val editedRow = IntArray(workingEdited.width)
        val outputRow = IntArray(workingEdited.width)
        val x0Lookup = IntArray(workingEdited.width)
        val x1Lookup = IntArray(workingEdited.width)
        val xWeightLookup = FloatArray(workingEdited.width)

        for (x in 0 until workingEdited.width) {
            val mx = x.toFloat() * (mask.width - 1) / (workingEdited.width - 1).coerceAtLeast(1)
            val x0 = floor(mx).toInt().coerceIn(0, mask.width - 1)
            x0Lookup[x] = x0
            x1Lookup[x] = (x0 + 1).coerceAtMost(mask.width - 1)
            xWeightLookup[x] = (mx - x0).coerceIn(0f, 1f)
        }

        for (y in 0 until workingEdited.height) {
            currentCoroutineContext().ensureActive()
            workingSource.getPixels(sourceRow, 0, workingSource.width, 0, y, workingSource.width, 1)
            workingEdited.getPixels(editedRow, 0, workingEdited.width, 0, y, workingEdited.width, 1)
            val my = y.toFloat() * (mask.height - 1) / (workingEdited.height - 1).coerceAtLeast(1)
            val y0 = floor(my).toInt().coerceIn(0, mask.height - 1)
            val y1 = (y0 + 1).coerceAtMost(mask.height - 1)
            val wy = (my - y0).coerceIn(0f, 1f)
            val row0 = y0 * mask.width
            val row1 = y1 * mask.width

            for (x in 0 until edited.width) {
                val x0 = x0Lookup[x]
                val x1 = x1Lookup[x]
                val wx = xWeightLookup[x]
                val top = mask.values[row0 + x0] * (1f - wx) + mask.values[row0 + x1] * wx
                val bottom = mask.values[row1 + x0] * (1f - wx) + mask.values[row1 + x1] * wx
                val confidence = (top * (1f - wy) + bottom * wy).coerceIn(0f, 1f)
                // Smooth confidence transitions to avoid a hard cutout edge.
                val person = smoothStep(0.20f, 0.82f, confidence)

                val original = sourceRow[x.coerceIn(0, workingSource.width - 1)]
                val sourceLuma = (54 * Color.red(original) + 183 * Color.green(original) +
                    19 * Color.blue(original)) / (256f * 255f)
                val pixel = editedRow[x]
                var r = Color.red(pixel).toFloat()
                var g = Color.green(pixel).toFloat()
                var b = Color.blue(pixel).toFloat()

                // DSLR-style fill flash: brighten the detected person while
                // pulling bright background tones down as slider strength rises.
                val editedLuma = (54f * r + 183f * g + 19f * b) / 256f
                val normalizedLuma = (editedLuma / 255f).coerceIn(0f, 1f)

                // Darker subjects receive more lift; bright subjects retain headroom.
                val subjectHeadroom = ((0.96f - normalizedLuma) / 0.72f).coerceIn(0f, 1f)
                val flashLift = 1f + 0.78f * amount * subjectHeadroom

                // Approximate bright-sky detection from background luminance.
                // Compress highlights progressively to reveal sky/cloud tone.
                val brightSky = smoothStep(0.34f, 0.88f, sourceLuma)
                val skyPullDown = 1f - 0.52f * amount * brightSky
                val backgroundShadowLift =
                    1f + 0.10f * amount * (1f - smoothStep(0.08f, 0.38f, sourceLuma))
                val backgroundGain = (skyPullDown * backgroundShadowLift).coerceIn(0.42f, 1.12f)

                // Blend with the soft person mask to keep edges feathered.
                val gain = (backgroundGain * (1f - person) + flashLift * person)
                    .coerceIn(0.42f, 1.78f)
                r = (r * gain).coerceIn(0f, 255f)
                g = (g * gain).coerceIn(0f, 255f)
                b = (b * gain).coerceIn(0f, 255f)
                outputRow[x] = Color.argb(Color.alpha(pixel), r.roundToInt(), g.roundToInt(), b.roundToInt())
            }
            output.setPixels(outputRow, 0, workingEdited.width, 0, y, workingEdited.width, 1)
        }
        if (workingSource !== source) workingSource.recycle()
        if (workingEdited !== edited) workingEdited.recycle()
        return output
    }

    private suspend fun detectPerson(source: Bitmap): MaskData? {
        val maxSide = 1024
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val input = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else source

        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        val segmenter = Segmentation.getClient(options)
        val closed = AtomicBoolean(false)
        fun closeSegmenter() {
            if (closed.compareAndSet(false, true)) segmenter.close()
        }

        return try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { closeSegmenter() }
                segmenter.process(InputImage.fromBitmap(input, 0))
                    .addOnSuccessListener { result ->
                        try {
                            val width = result.width
                            val height = result.height
                            val buffer = result.buffer.duplicate().order(ByteOrder.nativeOrder())
                            val values = FloatArray(width * height)
                            buffer.rewind()
                            for (i in values.indices) {
                                if (buffer.remaining() < 4) break
                                values[i] = buffer.float.coerceIn(0f, 1f)
                            }
                            if (continuation.isActive) {
                                continuation.resume(MaskData(width, height, values))
                            }
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resume(null)
                        } finally {
                            closeSegmenter()
                            if (input !== source && !input.isRecycled) input.recycle()
                        }
                    }
                    .addOnFailureListener {
                        if (continuation.isActive) continuation.resume(null)
                        closeSegmenter()
                        if (input !== source && !input.isRecycled) input.recycle()
                    }
            }
        } catch (_: Exception) {
            closeSegmenter()
            if (input !== source && !input.isRecycled) input.recycle()
            null
        }
    }

    private fun smoothStep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
