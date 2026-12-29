package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteOrder
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Local DSLR-style on-camera fill-flash simulation.
 * Always processes the untouched source photo; never builds on a preset or prior result.
 */
object SubjectRelight {
    private val cacheLock = Any()
    private var cachedSource = WeakReference<Bitmap>(null)
    private var cachedMask: MaskData? = null
    private var cachedScene: SceneProfile? = null

    private data class MaskData(val width: Int, val height: Int, val values: FloatArray)
    private data class SceneProfile(
        val averageLuma: Float,
        val shadowRatio: Float,
        val highlightRatio: Float,
        val verticalLightBias: Float
    )

    /**
     * One low-resolution scene pass per imported source. Slider renders reuse
     * this profile and the cached segmentation mask; no model work occurs while dragging.
     */
    suspend fun prepare(source: Bitmap) {
        val cached = synchronized(cacheLock) {
            cachedSource.get() === source && cachedMask != null && cachedScene != null
        }
        if (!cached) {
            val detected = detectPerson(source)
            val scene = analyzeScene(source)
            synchronized(cacheLock) {
                cachedSource = WeakReference(source)
                cachedMask = detected
                cachedScene = scene
            }
        }
    }

    private suspend fun analyzeScene(source: Bitmap): SceneProfile {
        val scale = minOf(1f, 96f / maxOf(source.width, source.height))
        val sample = if (scale < 1f) Bitmap.createScaledBitmap(
            source,
            (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1),
            true
        ) else source
        try {
            val row = IntArray(sample.width)
            var total = 0f
            var shadows = 0
            var highlights = 0
            var top = 0f
            var bottom = 0f
            var topCount = 0
            var bottomCount = 0
            for (y in 0 until sample.height) {
                currentCoroutineContext().ensureActive()
                sample.getPixels(row, 0, sample.width, 0, y, sample.width, 1)
                for (pixel in row) {
                    val luma = (0.2126f * Color.red(pixel) + 0.7152f * Color.green(pixel) +
                        0.0722f * Color.blue(pixel)) / 255f
                    total += luma
                    if (luma < 0.22f) shadows++
                    if (luma > 0.84f) highlights++
                    if (y < sample.height / 2) { top += luma; topCount++ }
                    else { bottom += luma; bottomCount++ }
                }
            }
            val count = (sample.width * sample.height).coerceAtLeast(1)
            val topMean = top / topCount.coerceAtLeast(1)
            val bottomMean = bottom / bottomCount.coerceAtLeast(1)
            return SceneProfile(
                averageLuma = total / count,
                shadowRatio = shadows.toFloat() / count,
                highlightRatio = highlights.toFloat() / count,
                verticalLightBias = topMean - bottomMean
            )
        } finally {
            if (sample !== source && !sample.isRecycled) sample.recycle()
        }
    }

    suspend fun apply(source: Bitmap, ignoredEdited: Bitmap, strength: Float = 1f, maxSide: Int? = null): Bitmap? {
        val amount = strength.coerceIn(0f, 1f)
        val scale = if (maxSide != null) minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height)) else 1f
        val working = if (scale < 1f) Bitmap.createScaledBitmap(
            source,
            (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1),
            true
        ) else source
        if (amount <= 0f) {
            val original = working.copy(Bitmap.Config.ARGB_8888, true)
            if (working !== source) working.recycle()
            return original
        }

        prepare(source)
        val cached = synchronized(cacheLock) {
            if (cachedSource.get() === source) cachedMask to cachedScene else null to null
        }
        val mask = cached.first
        val scene = cached.second ?: SceneProfile(0.5f, 0.25f, 0.08f, 0f)
        val maskWidth = mask?.width ?: 0
        val maskHeight = mask?.height ?: 0
        var subjectX = 0.5f
        var subjectY = 0.43f
        if (mask != null && mask.values.isNotEmpty()) {
            var sum = 0f
            var weightedX = 0f
            var weightedY = 0f
            for (y in 0 until mask.height step 3) {
                for (x in 0 until mask.width step 3) {
                    val weight = mask.values[y * mask.width + x].coerceIn(0f, 1f)
                    sum += weight
                    weightedX += (x.toFloat() / (mask.width - 1).coerceAtLeast(1)) * weight
                    weightedY += (y.toFloat() / (mask.height - 1).coerceAtLeast(1)) * weight
                }
            }
            if (sum > 0.5f) {
                subjectX = weightedX / sum
                subjectY = weightedY / sum
            }
        }

        val output = Bitmap.createBitmap(working.width, working.height, Bitmap.Config.ARGB_8888)
        val sourceRow = IntArray(working.width)
        val outputRow = IntArray(working.width)
        val x0Lookup = IntArray(working.width)
        val x1Lookup = IntArray(working.width)
        val xWeightLookup = FloatArray(working.width)
        val normalizedX = FloatArray(working.width)
        for (x in 0 until working.width) {
            normalizedX[x] = x.toFloat() / (working.width - 1).coerceAtLeast(1)
            if (mask != null) {
                val mx = normalizedX[x] * (maskWidth - 1)
                val x0 = floor(mx).toInt().coerceIn(0, maskWidth - 1)
                x0Lookup[x] = x0
                x1Lookup[x] = (x0 + 1).coerceAtMost(maskWidth - 1)
                xWeightLookup[x] = (mx - x0).coerceIn(0f, 1f)
            }
        }

        for (y in 0 until working.height) {
            currentCoroutineContext().ensureActive()
            working.getPixels(sourceRow, 0, working.width, 0, y, working.width, 1)
            val ny = y.toFloat() / (working.height - 1).coerceAtLeast(1)
            val my = if (mask != null) ny * (maskHeight - 1) else 0f
            val y0 = if (mask != null) floor(my).toInt().coerceIn(0, maskHeight - 1) else 0
            val y1 = if (mask != null) (y0 + 1).coerceAtMost(maskHeight - 1) else 0
            val wy = if (mask != null) (my - y0).coerceIn(0f, 1f) else 0f

            for (x in 0 until working.width) {
                val pixel = sourceRow[x]
                val r = Color.red(pixel).toFloat()
                val g = Color.green(pixel).toFloat()
                val b = Color.blue(pixel).toFloat()
                val luma = ((0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f).coerceIn(0f, 1f)

                val person = if (mask != null) {
                    val x0 = x0Lookup[x]
                    val x1 = x1Lookup[x]
                    val wx = xWeightLookup[x]
                    val row0 = y0 * maskWidth
                    val row1 = y1 * maskWidth
                    val top = mask.values[row0 + x0] * (1f - wx) + mask.values[row0 + x1] * wx
                    val bottom = mask.values[row1 + x0] * (1f - wx) + mask.values[row1 + x1] * wx
                    smoothStep(0.08f, 0.92f, top * (1f - wy) + bottom * wy)
                } else {
                    val dx0 = (normalizedX[x] - 0.5f) / 0.34f
                    val dy0 = (ny - 0.43f) / 0.48f
                    1f - smoothStep(0.55f, 1.55f, dx0 * dx0 + dy0 * dy0)
                }

                val dx = (normalizedX[x] - subjectX) / 0.62f
                val dy = (ny - subjectY) / 0.82f
                val radial = exp(-1.05f * (dx * dx + dy * dy)).coerceIn(0f, 1f)
                // Scene-aware flash: prioritize the segmented person and keep
                // the ambient background close to its original exposure.
                val sceneFill = (0.30f + (0.52f - scene.averageLuma).coerceIn(-0.18f, 0.38f) * 0.48f)
                    .coerceIn(0.20f, 0.52f)
                val flashField = if (mask != null) {
                    (0.035f + 0.965f * person + 0.08f * radial * (1f - person)).coerceIn(0f, 1f)
                } else {
                    (0.12f + 0.88f * radial).coerceIn(0f, 1f)
                }

                val shadowWeight = 1f - smoothStep(0.20f, 0.76f, luma)
                val midtoneWeight = smoothStep(0.035f, 0.26f, luma) * (1f - smoothStep(0.68f, 0.93f, luma))
                val highlightProtection = 1f - smoothStep(0.76f, 0.98f, luma)
                val backgroundProtection = if (mask != null) (0.16f + 0.84f * person) else 1f
                val exposureNeed = (0.72f + scene.shadowRatio * 0.55f - scene.highlightRatio * 0.42f)
                    .coerceIn(0.48f, 1.12f)
                val recovery = amount * sceneFill * exposureNeed * flashField * backgroundProtection *
                    highlightProtection * (0.56f * shadowWeight + 0.24f * midtoneWeight)
                val targetLuma = (luma + (1f - luma) * recovery).coerceIn(0f, 0.985f)
                val gain = if (luma > 0.012f) (targetLuma / luma).coerceIn(1f, 1.72f) else 1f + recovery * 1.35f

                outputRow[x] = Color.argb(
                    Color.alpha(pixel),
                    (r * gain).coerceIn(0f, 255f).roundToInt(),
                    (g * gain).coerceIn(0f, 255f).roundToInt(),
                    (b * gain).coerceIn(0f, 255f).roundToInt()
                )
            }
            output.setPixels(outputRow, 0, working.width, 0, y, working.width, 1)
        }
        if (working !== source) working.recycle()
        return output
    }

    private suspend fun detectPerson(source: Bitmap): MaskData? {
        val maxSide = 1024
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val input = if (scale < 1f) Bitmap.createScaledBitmap(
            source,
            (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1),
            true
        ) else source
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        val segmenter = Segmentation.getClient(options)
        val closed = AtomicBoolean(false)
        fun closeSegmenter() { if (closed.compareAndSet(false, true)) segmenter.close() }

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
                            if (continuation.isActive) continuation.resume(MaskData(width, height, softenMask(values, width, height)))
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

    /** Gaussian feathering of ML Kit confidence edges to reduce cut-out halos. */
    private fun softenMask(input: FloatArray, width: Int, height: Int): FloatArray {
        if (width < 3 || height < 3 || input.size != width * height) return input
        val kernel = floatArrayOf(1f, 4f, 6f, 4f, 1f)
        val temp = FloatArray(input.size)
        val output = FloatArray(input.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var sum = 0f
                for (k in -2..2) sum += input[row + (x + k).coerceIn(0, width - 1)] * kernel[k + 2]
                temp[row + x] = sum / 16f
            }
        }
        for (y in 0 until height) {
            for (x in 0 until width) {
                var sum = 0f
                for (k in -2..2) sum += temp[(y + k).coerceIn(0, height - 1) * width + x] * kernel[k + 2]
                output[y * width + x] = (sum / 16f).coerceIn(0f, 1f)
            }
        }
        return output
    }

    private fun smoothStep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
