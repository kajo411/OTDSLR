package com.kajo.otdslr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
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
 * Scene analysis and subject-mask provider for local photo relighting.
 * Harsh Flash is rendered by FlashIlluminationEngine, independently of the relight presets.
 */
object SubjectRelight {
    private val cacheLock = Any()
    private var cachedSource = WeakReference<Bitmap>(null)
    private var cachedMask: MaskData? = null
    private var cachedFaces: List<FaceRegion>? = null
    private var cachedDepth: NeuralDepthEstimator.DepthMap? = null
    private var cachedDepthAttempted = false
    private var cachedScene: SceneProfile? = null

    data class AutoSettings(
        val strength: Float, val lightX: Float, val lightY: Float,
        val softness: Float, val falloff: Float, val ambientBalance: Float,
        val shouldApply: Boolean
    )

    internal data class MaskData(val width: Int, val height: Int, val values: FloatArray)
    /** Normalized face bounds from ML Kit; used only as a soft regional light guide. */
    internal data class FaceRegion(val centerX: Float, val centerY: Float, val halfWidth: Float, val halfHeight: Float)
    private data class SceneProfile(
        val averageLuma: Float,
        val shadowRatio: Float,
        val highlightRatio: Float,
        val verticalLightBias: Float,
        val horizontalLightBias: Float,
        val subjectLuma: Float,
        val backgroundLuma: Float,
        val subjectShadowRatio: Float,
        val subjectHighlightRatio: Float,
        val subjectCoverage: Float,
        val subjectContrast: Float,
        val localLuma: FloatArray,
        val gridWidth: Int,
        val gridHeight: Int
    )

    /**
     * One low-resolution scene pass per imported source. Slider renders reuse
     * this profile and the cached segmentation mask; no model work occurs while dragging.
     */
    suspend fun prepare(source: Bitmap, context: Context, forceReanalyze: Boolean = false, includeDepth: Boolean = false) {
        val cached = synchronized(cacheLock) {
            cachedSource.get() === source && cachedScene != null && cachedMask != null && cachedFaces != null && (!includeDepth || cachedDepthAttempted)
        }
        if (!cached || forceReanalyze) {
            // Build the replacement off-cache. A failed re-analysis never destroys
            // the last usable mask/profile shown to the editor.
            val detected = detectPerson(source)
            val faces = detectFaces(source)
            // Neural depth is optional at runtime: if model download or GPU inference
            // is unavailable, the 2D light path remains available without crashing.
            val depth = if (includeDepth) NeuralDepthEstimator.estimate(context.applicationContext, source) else null
            val scene = analyzeScene(source, detected)
            currentCoroutineContext().ensureActive()
            synchronized(cacheLock) {
                if (!source.isRecycled) {
                    cachedSource = WeakReference(source)
                    cachedMask = detected
                    cachedFaces = faces
                    cachedDepth = depth
                    cachedDepthAttempted = includeDepth
                    cachedScene = scene
                }
            }
        }
    }

    /**
     * Creates a transparent, feathered guidance overlay from the actual ML Kit
     * subject-confidence mask. Warm colors mark underexposed subject pixels;
     * teal marks subject pixels that already have adequate light. Background
     * pixels remain clear so the overlay does not suggest lighting the whole frame.
     */
    fun createGuidanceOverlay(source: Bitmap, maxSide: Int = 1024): Bitmap? {
        val mask = synchronized(cacheLock) {
            if (cachedSource.get() === source) cachedMask else null
        } ?: return null
        if (source.isRecycled || mask.values.isEmpty()) return null

        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val width = (source.width * scale).roundToInt().coerceAtLeast(1)
        val height = (source.height * scale).roundToInt().coerceAtLeast(1)
        val sample = if (width != source.width || height != source.height)
            Bitmap.createScaledBitmap(source, width, height, true) else source
        try {
            val overlay = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val row = IntArray(width)
            val out = IntArray(width)
            for (y in 0 until height) {
                sample.getPixels(row, 0, width, 0, y, width, 1)
                val my = y.toFloat() / (height - 1).coerceAtLeast(1) * (mask.height - 1)
                val y0 = floor(my).toInt().coerceIn(0, mask.height - 1)
                val y1 = (y0 + 1).coerceAtMost(mask.height - 1)
                val fy = (my - y0).coerceIn(0f, 1f)
                for (x in 0 until width) {
                    val mx = x.toFloat() / (width - 1).coerceAtLeast(1) * (mask.width - 1)
                    val x0 = floor(mx).toInt().coerceIn(0, mask.width - 1)
                    val x1 = (x0 + 1).coerceAtMost(mask.width - 1)
                    val fx = (mx - x0).coerceIn(0f, 1f)
                    val top = mask.values[y0 * mask.width + x0] * (1f - fx) +
                        mask.values[y0 * mask.width + x1] * fx
                    val bottom = mask.values[y1 * mask.width + x0] * (1f - fx) +
                        mask.values[y1 * mask.width + x1] * fx
                    val confidence = top * (1f - fy) + bottom * fy
                    if (confidence < 0.12f) {
                        out[x] = Color.TRANSPARENT
                    } else {
                        val pixel = row[x]
                        val luma = (0.2126f * Color.red(pixel) + 0.7152f * Color.green(pixel) +
                            0.0722f * Color.blue(pixel)) / 255f
                        val need = ((0.52f - luma) / 0.42f).coerceIn(0f, 1f)
                        val edge = smoothStep(0.12f, 0.88f, confidence)
                        val alpha = (edge * (52f + need * 112f)).roundToInt().coerceIn(0, 164)
                        val red = if (need > 0.42f) 255 else 40
                        val green = if (need > 0.42f) (104f - need * 42f).roundToInt() else 220
                        val blue = if (need > 0.42f) 48 else 190
                        out[x] = Color.argb(alpha, red, green, blue)
                    }
                }
                overlay.setPixels(out, 0, width, 0, y, width, 1)
            }
            return overlay
        } finally {
            if (sample !== source && !sample.isRecycled) sample.recycle()
        }
    }

    private suspend fun analyzeScene(source: Bitmap, mask: MaskData?): SceneProfile {
        val scale = minOf(1f, 192f / maxOf(source.width, source.height))
        val sample = if (scale < 1f) Bitmap.createScaledBitmap(
            source,
            (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1),
            true
        ) else source
        try {
            // A low-resolution luminance grid lets the renderer react to local
            // shadow/highlight regions instead of applying one global exposure.
            val gridW = 12
            val gridH = 12
            val sums = FloatArray(gridW * gridH)
            val counts = IntArray(gridW * gridH)
            val subjectSums = FloatArray(gridW * gridH)
            val subjectWeights = FloatArray(gridW * gridH)
            val row = IntArray(sample.width)
            var total = 0f
            var shadows = 0
            var highlights = 0
            var subjectTotal = 0f
            var subjectCount = 0f
            var subjectShadows = 0
            var subjectHighlights = 0
            var subjectMin = 1f
            var subjectMax = 0f
            var backgroundTotal = 0f
            var backgroundCount = 0f
            var top = 0f
            var bottom = 0f
            var left = 0f
            var right = 0f
            var topCount = 0
            var bottomCount = 0
            var leftCount = 0
            var rightCount = 0
            for (y in 0 until sample.height) {
                currentCoroutineContext().ensureActive()
                sample.getPixels(row, 0, sample.width, 0, y, sample.width, 1)
                val gy = (y * gridH / sample.height).coerceIn(0, gridH - 1)
                for (x in row.indices) {
                    val pixel = row[x]
                    val luma = (0.2126f * Color.red(pixel) + 0.7152f * Color.green(pixel) +
                        0.0722f * Color.blue(pixel)) / 255f
                    val gx = (x * gridW / sample.width).coerceIn(0, gridW - 1)
                    val cell = gy * gridW + gx
                    total += luma
                    sums[cell] += luma
                    counts[cell]++
                    if (luma < 0.22f) shadows++
                    if (luma > 0.84f) highlights++
                    if (y < sample.height / 2) { top += luma; topCount++ }
                    else { bottom += luma; bottomCount++ }
                    if (x < sample.width / 2) { left += luma; leftCount++ }
                    else { right += luma; rightCount++ }

                    val maskWeight = if (mask != null) {
                        val mx = (x.toFloat() / (sample.width - 1).coerceAtLeast(1) * (mask.width - 1))
                            .roundToInt().coerceIn(0, mask.width - 1)
                        val my = (y.toFloat() / (sample.height - 1).coerceAtLeast(1) * (mask.height - 1))
                            .roundToInt().coerceIn(0, mask.height - 1)
                        mask.values[my * mask.width + mx].coerceIn(0f, 1f)
                    } else 0f
                    if (maskWeight > 0.35f) {
                        subjectTotal += luma * maskWeight
                        subjectCount += maskWeight
                        if (luma < 0.28f) subjectShadows++
                        if (luma > 0.86f) subjectHighlights++
                        subjectMin = minOf(subjectMin, luma)
                        subjectMax = maxOf(subjectMax, luma)
                        subjectSums[cell] += luma * maskWeight
                        subjectWeights[cell] += maskWeight
                    } else {
                        backgroundTotal += luma
                        backgroundCount++
                    }
                }
            }
            val count = (sample.width * sample.height).coerceAtLeast(1)
            val local = FloatArray(gridW * gridH) { i ->
                if (counts[i] > 0) sums[i] / counts[i] else total / count
            }
            // Keep subject-vs-background exposure as a robust backlight signal.
            val subjectMean = if (subjectCount > 1f) subjectTotal / subjectCount else total / count
            val backgroundMean = if (backgroundCount > 1f) backgroundTotal / backgroundCount else total / count
            val subjectPixelCount = subjectCount.roundToInt().coerceAtLeast(1)
            val subjectShadowRatio = if (mask != null && subjectCount > 1f)
                subjectShadows.toFloat() / subjectPixelCount else shadows.toFloat() / count
            val subjectHighlightRatio = if (mask != null && subjectCount > 1f)
                subjectHighlights.toFloat() / subjectPixelCount else highlights.toFloat() / count
            val subjectCoverage = if (mask != null) (subjectCount / count).coerceIn(0f, 1f) else 0f
            val subjectContrast = if (mask != null && subjectCount > 1f)
                (subjectMax - subjectMin).coerceIn(0f, 1f) else (highlights - shadows).toFloat().let { kotlin.math.abs(it) / count }
            // Where a tile contains a person, blend its local average toward the
            // subject's own luminance so the flash is not fooled by a bright sky.
            for (i in local.indices) {
                if (subjectWeights[i] > 0.5f) {
                    val personMean = subjectSums[i] / subjectWeights[i]
                    local[i] = local[i] * 0.35f + personMean * 0.65f
                }
            }
            return SceneProfile(
                averageLuma = total / count,
                shadowRatio = shadows.toFloat() / count,
                highlightRatio = highlights.toFloat() / count,
                verticalLightBias = top / topCount.coerceAtLeast(1) - bottom / bottomCount.coerceAtLeast(1),
                horizontalLightBias = left / leftCount.coerceAtLeast(1) - right / rightCount.coerceAtLeast(1),
                subjectLuma = subjectMean,
                backgroundLuma = backgroundMean,
                subjectShadowRatio = subjectShadowRatio,
                subjectHighlightRatio = subjectHighlightRatio,
                subjectCoverage = subjectCoverage,
                subjectContrast = subjectContrast,
                localLuma = local,
                gridWidth = gridW,
                gridHeight = gridH
            )
        } finally {
            if (sample !== source && !sample.isRecycled) sample.recycle()
        }
    }

    /** Derive restrained subject-centered fill-light settings from the analyzed scene. */
    fun autoSettings(source: Bitmap): AutoSettings {
        val (mask, scene) = synchronized(cacheLock) {
            if (cachedSource.get() === source) cachedMask to cachedScene else null to null
        }
        val subjectLuma = scene?.subjectLuma ?: scene?.averageLuma ?: 0.48f
        val backgroundLuma = scene?.backgroundLuma ?: scene?.averageLuma ?: 0.48f
        val backlight = (backgroundLuma - subjectLuma).coerceIn(0f, 0.65f)
        val shadowNeed = (0.54f - subjectLuma).coerceIn(0f, 0.48f)
        val subjectShadows = scene?.subjectShadowRatio ?: 0.22f
        val subjectHighlights = scene?.subjectHighlightRatio ?: 0.08f
        val subjectCoverage = scene?.subjectCoverage ?: 0f
        val contrastNeed = (scene?.subjectContrast ?: 0.35f).coerceIn(0f, 1f)
        // Do not over-light already bright subjects. Increase fill only when
        // the detected person is genuinely underexposed or backlit.
        val confidenceScale = if (subjectCoverage > 0.015f) 1f else 0.72f
        // Estimate how much corrective light is justified, while strongly
        // protecting already-bright subject regions from clipping.
        val highlightRisk = (subjectHighlights * 1.55f +
            (subjectLuma - 0.66f).coerceAtLeast(0f) * 0.85f).coerceIn(0f, 0.72f)
        val unevenLighting = (contrastNeed * 0.18f + subjectShadows * 0.30f).coerceIn(0f, 0.42f)
        val correctionNeed = (shadowNeed * 0.52f + backlight * 0.44f +
            subjectShadows * 0.34f + unevenLighting - highlightRisk * 0.52f)
            .coerceIn(0f, 0.72f)
        val strength = ((0.16f + correctionNeed * 0.86f) * confidenceScale)
            .coerceIn(0.14f, 0.76f)
        var centerX = 0.5f
        var centerY = 0.43f
        if (mask != null && mask.values.isNotEmpty()) {
            var weightSum = 0f; var xSum = 0f; var ySum = 0f
            for (y in 0 until mask.height step 3) for (x in 0 until mask.width step 3) {
                val w = mask.values[y * mask.width + x].coerceIn(0f, 1f)
                weightSum += w
                xSum += x.toFloat() / (mask.width - 1).coerceAtLeast(1) * w
                ySum += y.toFloat() / (mask.height - 1).coerceAtLeast(1) * w
            }
            if (weightSum > 0.5f) {
                centerX = (xSum / weightSum).coerceIn(0.05f, 0.95f)
                centerY = (ySum / weightSum).coerceIn(0.08f, 0.90f)
            }
        }
        // Follow the dominant ambient direction instead of always placing
        // the virtual light at the subject centroid.
        val horizontalBias = scene?.horizontalLightBias ?: 0f
        val verticalBias = scene?.verticalLightBias ?: 0f
        centerX = (centerX + horizontalBias.coerceIn(-0.24f, 0.24f) * 0.72f)
            .coerceIn(0.05f, 0.95f)
        centerY = (centerY - verticalBias.coerceIn(-0.24f, 0.24f) * 0.72f)
            .coerceIn(0.07f, 0.93f)

        val adaptiveSoftness = (0.76f + (1f - contrastNeed) * 0.14f -
            subjectHighlights * 0.10f).coerceIn(0.64f, 0.92f)
        val adaptiveFalloff = (0.26f + contrastNeed * 0.26f + backlight * 0.16f)
            .coerceIn(0.24f, 0.66f)
        val adaptiveAmbient = (0.42f + subjectHighlights * 0.24f -
            backlight * 0.14f + subjectShadows * 0.12f).coerceIn(0.30f, 0.72f)
        val hasReliableSubject = mask != null && scene != null && subjectCoverage > 0.015f
        val needsFill = shadowNeed > 0.055f || backlight > 0.075f ||
            subjectShadows > 0.24f || (contrastNeed > 0.58f && subjectLuma < 0.58f)
        val shouldApply = hasReliableSubject && needsFill && correctionNeed > 0.075f &&
            strength >= 0.20f && subjectHighlights < 0.58f
        return AutoSettings(
            strength, centerX, centerY, adaptiveSoftness, adaptiveFalloff, adaptiveAmbient,
            shouldApply
        )
    }

    suspend fun apply(context: Context, source: Bitmap, ignoredEdited: Bitmap, strength: Float = 1f, maxSide: Int? = null, lightX: Float = 0.5f, lightY: Float = 0.43f, softness: Float = 0.58f, falloff: Float = 0.54f, ambientBalance: Float = 0.35f, backgroundDimAmount: Float = 0.065f, directFlash: Boolean = false): Bitmap? {
        val amount = strength.coerceIn(0f, 1f)
        val lightCenterX = lightX.coerceIn(0.05f, 0.95f)
        val lightCenterY = lightY.coerceIn(0.07f, 0.93f)
        val softnessValue = softness.coerceIn(0f, 1f)
        val falloffValue = falloff.coerceIn(0f, 1f)
        val ambientValue = ambientBalance.coerceIn(0f, 1f)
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

        prepare(source, context.applicationContext, includeDepth = directFlash)
        val cached = synchronized(cacheLock) {
            if (cachedSource.get() === source) arrayOf<Any?>(cachedMask, cachedScene, cachedFaces, cachedDepth) else arrayOf<Any?>(null, null, null, null)
        }
        val mask = cached[0] as? MaskData
        val faces = (cached[2] as? List<FaceRegion>).orEmpty()
        val depth = cached[3] as? NeuralDepthEstimator.DepthMap
        val scene = cached[1] as? SceneProfile ?: SceneProfile(0.5f, 0.25f, 0.08f, 0f, 0f, 0.5f, 0.5f, 0.22f, 0.08f, 0f, 0.35f, FloatArray(1) { 0.5f }, 1, 1)
        // Harsh Flash must never fall back to an oval/guessed subject region.
        // If person segmentation is unavailable, fail safely instead of
        // lighting arbitrary central pixels or darkening the whole background.
        if (directFlash && (mask == null || scene.subjectCoverage < 0.015f)) {
            if (working !== source && !working.isRecycled) working.recycle()
            return null
        }
        // Harsh Flash now has its own renderer. It never enters the old preset
        // relighting path, so there is no global finish stack or synthetic DOF.
        if (directFlash) {
            return try {
                FlashIlluminationEngine.render(
                    source = working,
                    mask = mask!!,
                    faces = faces,
                    depth = depth,
                    strength = amount,
                    subjectLuma = scene.subjectLuma,
                    subjectShadowRatio = scene.subjectShadowRatio
                )
            } finally {
                if (working !== source && !working.isRecycled) working.recycle()
            }
        }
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

        // Precompute all coordinates and spatial light terms once per axis.
        // The inner pixel loop then avoids floor(), exp(), and repeated grid math.
        val sceneX0 = IntArray(working.width)
        val sceneX1 = IntArray(working.width)
        val sceneTx = FloatArray(working.width)
        val radialX = FloatArray(working.width)
        val normalizedX = FloatArray(working.width)
        val x0Lookup = IntArray(working.width)
        val x1Lookup = IntArray(working.width)
        val xWeightLookup = FloatArray(working.width)
        for (x in 0 until working.width) {
            val nx = x.toFloat() / (working.width - 1).coerceAtLeast(1)
            normalizedX[x] = nx
            val gx = nx * (scene.gridWidth - 1)
            val gx0 = floor(gx).toInt().coerceIn(0, scene.gridWidth - 1)
            sceneX0[x] = gx0
            sceneX1[x] = (gx0 + 1).coerceAtMost(scene.gridWidth - 1)
            sceneTx[x] = (gx - gx0).coerceIn(0f, 1f)
            val dx = (nx - lightCenterX) / (0.24f + softnessValue * 0.58f)
            radialX[x] = exp(-(0.48f + falloffValue * 2.15f) * dx * dx)
            if (mask != null) {
                val mx = nx * (maskWidth - 1)
                val mx0 = floor(mx).toInt().coerceIn(0, maskWidth - 1)
                x0Lookup[x] = mx0
                x1Lookup[x] = (mx0 + 1).coerceAtMost(maskWidth - 1)
                xWeightLookup[x] = (mx - mx0).coerceIn(0f, 1f)
            }
        }

        val maskY0 = IntArray(working.height)
        val maskY1 = IntArray(working.height)
        val maskWy = FloatArray(working.height)
        val sceneY0 = IntArray(working.height)
        val sceneY1 = IntArray(working.height)
        val sceneTy = FloatArray(working.height)
        val radialY = FloatArray(working.height)
        val normalizedY = FloatArray(working.height)
        for (y in 0 until working.height) {
            val ny = y.toFloat() / (working.height - 1).coerceAtLeast(1)
            normalizedY[y] = ny
            if (mask != null) {
                val my = ny * (maskHeight - 1)
                val my0 = floor(my).toInt().coerceIn(0, maskHeight - 1)
                maskY0[y] = my0
                maskY1[y] = (my0 + 1).coerceAtMost(maskHeight - 1)
                maskWy[y] = (my - my0).coerceIn(0f, 1f)
            }
            val gy = ny * (scene.gridHeight - 1)
            val gy0 = floor(gy).toInt().coerceIn(0, scene.gridHeight - 1)
            sceneY0[y] = gy0
            sceneY1[y] = (gy0 + 1).coerceAtMost(scene.gridHeight - 1)
            sceneTy[y] = (gy - gy0).coerceIn(0f, 1f)
            val dy = (ny - lightCenterY) / (0.30f + softnessValue * 0.64f)
            radialY[y] = exp(-(0.48f + falloffValue * 2.15f) * dy * dy)
        }

        // Batched Bitmap access reduces JNI crossings and row overhead.
        val tileHeight = 16
        val relitRgb = FloatArray(3)
        val sourceTile = IntArray(working.width * tileHeight)
        val outputTile = IntArray(working.width * tileHeight)
        for (tileTop in 0 until working.height step tileHeight) {
            currentCoroutineContext().ensureActive()
            val tileRows = minOf(tileHeight, working.height - tileTop)
            working.getPixels(sourceTile, 0, working.width, 0, tileTop, working.width, tileRows)
            for (tileY in 0 until tileRows) {
                val y = tileTop + tileY
                val rowOffset = tileY * working.width
                val ny = normalizedY[y]
                val y0 = maskY0[y]
                val y1 = maskY1[y]
                val wy = maskWy[y]
                val maskRow0 = y0 * maskWidth
                val maskRow1 = y1 * maskWidth
                val gy0 = sceneY0[y]
                val gy1 = sceneY1[y]
                val ty = sceneTy[y]
                val gridRow0 = gy0 * scene.gridWidth
                val gridRow1 = gy1 * scene.gridWidth
                val radialYValue = radialY[y]

                for (x in 0 until working.width) {
                    val pixel = sourceTile[rowOffset + x]
                    val r = Color.red(pixel).toFloat()
                    val g = Color.green(pixel).toFloat()
                    val b = Color.blue(pixel).toFloat()
                    val luma = ((0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f).coerceIn(0f, 1f)

                    val personConfidence = if (mask != null) {
                        val x0 = x0Lookup[x]
                        val x1 = x1Lookup[x]
                        val wx = xWeightLookup[x]
                        val top = mask.values[maskRow0 + x0] * (1f - wx) + mask.values[maskRow0 + x1] * wx
                        val bottom = mask.values[maskRow1 + x0] * (1f - wx) + mask.values[maskRow1 + x1] * wx
                        (top * (1f - wy) + bottom * wy).coerceIn(0f, 1f)
                    } else {
                        val dx0 = (normalizedX[x] - 0.5f) / 0.34f
                        val dy0 = (ny - 0.43f) / 0.48f
                        1f - smoothStep(0.55f, 1.55f, dx0 * dx0 + dy0 * dy0)
                    }
                    val person = smoothStep(0.08f, 0.92f, personConfidence)

                    val gx0 = sceneX0[x]
                    val gx1 = sceneX1[x]
                    val tx = sceneTx[x]
                    val gridTop = scene.localLuma[gridRow0 + gx0] * (1f - tx) +
                        scene.localLuma[gridRow0 + gx1] * tx
                    val gridBottom = scene.localLuma[gridRow1 + gx0] * (1f - tx) +
                        scene.localLuma[gridRow1 + gx1] * tx
                    val localAmbient = gridTop * (1f - ty) + gridBottom * ty
                    val backlightGap = (scene.backgroundLuma - scene.subjectLuma).coerceIn(0f, 0.75f)
                    val backlightBoost = 1f + backlightGap * 0.65f
                    val sceneFill = ((0.30f + (0.52f - localAmbient).coerceIn(-0.18f, 0.42f) * 0.48f)
                        .coerceIn(0.20f, 0.55f) * (1f - ambientValue * 0.42f) + ambientValue * 0.18f) * backlightBoost
                    // Estimate local surface orientation from the smoothed scene field.
                    // These are conservative image-space cues, not a learned depth/normal map.
                    val leftX = (gx0 - 1).coerceAtLeast(0)
                    val rightX = (gx1 + 1).coerceAtMost(scene.gridWidth - 1)
                    val topY = (gy0 - 1).coerceAtLeast(0)
                    val bottomY = (gy1 + 1).coerceAtMost(scene.gridHeight - 1)
                    val leftTop = scene.localLuma[gridRow0 + leftX] * (1f - ty) +
                        scene.localLuma[gridRow1 + leftX] * ty
                    val rightTop = scene.localLuma[gridRow0 + rightX] * (1f - ty) +
                        scene.localLuma[gridRow1 + rightX] * ty
                    val topLeft = scene.localLuma[topY * scene.gridWidth + gx0] * (1f - tx) +
                        scene.localLuma[topY * scene.gridWidth + gx1] * tx
                    val bottomLeft = scene.localLuma[bottomY * scene.gridWidth + gx0] * (1f - tx) +
                        scene.localLuma[bottomY * scene.gridWidth + gx1] * tx
                    val gradientX = (rightTop - leftTop) * 0.5f
                    val gradientY = (bottomLeft - topLeft) * 0.5f

                    RelightLighting.shade(
                        x = normalizedX[x],
                        y = ny,
                        luminance = luma,
                        localLuminance = localAmbient,
                        gradientX = gradientX,
                        gradientY = gradientY,
                        subjectMask = person,
                        strength = amount,
                        keyX = lightCenterX,
                        keyY = lightCenterY,
                        softness = softnessValue,
                        falloff = falloffValue,
                        ambientBalance = ambientValue,
                        backgroundDimAmount = backgroundDimAmount,
                        red = r,
                        green = g,
                        blue = b,
                        output = relitRgb
                    )
                    outputTile[rowOffset + x] = Color.argb(
                        Color.alpha(pixel),
                        relitRgb[0].roundToInt(),
                        relitRgb[1].roundToInt(),
                        relitRgb[2].roundToInt()
                    )
                }
            }
            output.setPixels(outputTile, 0, working.width, 0, tileTop, working.width, tileRows)
        }
        if (!directFlash && mask != null && mask.values.isNotEmpty()) {
            applySubtleBackgroundDefocus(output, mask, amount)
        }
        if (working !== source) working.recycle()
        return output
    }


    /**
     * Restrained Nikon-inspired shallow-DOF approximation.
     * The person matte protects the subject; background colors are blurred with
     * a confidence-weighted kernel so subject pixels do not bleed into hair edges.
     * This is a subtle defocus simulation, not a true depth map or optical lens model.
     */
    private suspend fun applySubtleBackgroundDefocus(
        bitmap: Bitmap,
        mask: MaskData,
        strength: Float
    ) {
        if (bitmap.isRecycled || mask.values.isEmpty() || strength < 0.08f) return
        val scale = minOf(1f, 900f / maxOf(bitmap.width, bitmap.height))
        val lowWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val lowHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val lowBitmap = if (lowWidth != bitmap.width || lowHeight != bitmap.height)
            Bitmap.createScaledBitmap(bitmap, lowWidth, lowHeight, true) else bitmap
        try {
            val count = lowWidth * lowHeight
            val pixels = IntArray(count)
            lowBitmap.getPixels(pixels, 0, lowWidth, 0, 0, lowWidth, lowHeight)
            val red = IntArray(count)
            val green = IntArray(count)
            val blue = IntArray(count)
            val matte = IntArray(count)
            for (y in 0 until lowHeight) {
                currentCoroutineContext().ensureActive()
                val my = y.toFloat() / (lowHeight - 1).coerceAtLeast(1) * (mask.height - 1)
                val y0 = floor(my).toInt().coerceIn(0, mask.height - 1)
                val y1 = (y0 + 1).coerceAtMost(mask.height - 1)
                val fy = my - y0
                for (x in 0 until lowWidth) {
                    val mx = x.toFloat() / (lowWidth - 1).coerceAtLeast(1) * (mask.width - 1)
                    val x0 = floor(mx).toInt().coerceIn(0, mask.width - 1)
                    val x1 = (x0 + 1).coerceAtMost(mask.width - 1)
                    val fx = mx - x0
                    val top = mask.values[y0 * mask.width + x0] * (1f - fx) +
                        mask.values[y0 * mask.width + x1] * fx
                    val bottom = mask.values[y1 * mask.width + x0] * (1f - fx) +
                        mask.values[y1 * mask.width + x1] * fx
                    val confidence = top * (1f - fy) + bottom * fy
                    val backgroundWeight = (1f - smoothStep(0.16f, 0.86f, confidence))
                        .coerceIn(0f, 1f)
                    val weight = (backgroundWeight * 255f).roundToInt()
                    val index = y * lowWidth + x
                    val pixel = pixels[index]
                    red[index] = Color.red(pixel) * weight / 255
                    green[index] = Color.green(pixel) * weight / 255
                    blue[index] = Color.blue(pixel) * weight / 255
                    matte[index] = weight
                }
            }
            val temp = IntArray(count)
            val radius = 2
            boxBlurChannel(red, lowWidth, lowHeight, radius, temp)
            boxBlurChannel(green, lowWidth, lowHeight, radius, temp)
            boxBlurChannel(blue, lowWidth, lowHeight, radius, temp)
            boxBlurChannel(matte, lowWidth, lowHeight, radius, temp)

            val maxMix = (0.18f + strength * 0.18f).coerceIn(0.18f, 0.32f)
            val row = IntArray(bitmap.width)
            val outputRow = IntArray(bitmap.width)
            for (y in 0 until bitmap.height) {
                if (y % 24 == 0) currentCoroutineContext().ensureActive()
                bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
                val my = y.toFloat() / (bitmap.height - 1).coerceAtLeast(1) * (mask.height - 1)
                val y0 = floor(my).toInt().coerceIn(0, mask.height - 1)
                val y1 = (y0 + 1).coerceAtMost(mask.height - 1)
                val fy = my - y0
                val lowY = y.toFloat() / (bitmap.height - 1).coerceAtLeast(1) * (lowHeight - 1)
                val ly0 = floor(lowY).toInt().coerceIn(0, lowHeight - 1)
                val ly1 = (ly0 + 1).coerceAtMost(lowHeight - 1)
                val lfy = lowY - ly0
                for (x in 0 until bitmap.width) {
                    val mx = x.toFloat() / (bitmap.width - 1).coerceAtLeast(1) * (mask.width - 1)
                    val x0 = floor(mx).toInt().coerceIn(0, mask.width - 1)
                    val x1 = (x0 + 1).coerceAtMost(mask.width - 1)
                    val fx = mx - x0
                    val top = mask.values[y0 * mask.width + x0] * (1f - fx) +
                        mask.values[y0 * mask.width + x1] * fx
                    val bottom = mask.values[y1 * mask.width + x0] * (1f - fx) +
                        mask.values[y1 * mask.width + x1] * fx
                    val confidence = top * (1f - fy) + bottom * fy
                    val backgroundWeight = (1f - smoothStep(0.16f, 0.86f, confidence))
                        .coerceIn(0f, 1f)
                    if (backgroundWeight < 0.015f) {
                        outputRow[x] = row[x]
                        continue
                    }

                    val lowX = x.toFloat() / (bitmap.width - 1).coerceAtLeast(1) * (lowWidth - 1)
                    val lx0 = floor(lowX).toInt().coerceIn(0, lowWidth - 1)
                    val lx1 = (lx0 + 1).coerceAtMost(lowWidth - 1)
                    val lfx = lowX - lx0
                    val i00 = ly0 * lowWidth + lx0
                    val i01 = ly0 * lowWidth + lx1
                    val i10 = ly1 * lowWidth + lx0
                    val i11 = ly1 * lowWidth + lx1
                    val weightTop = matte[i00] * (1f - lfx) + matte[i01] * lfx
                    val weightBottom = matte[i10] * (1f - lfx) + matte[i11] * lfx
                    val weight = (weightTop * (1f - lfy) + weightBottom * lfy).coerceAtLeast(1f)
                    val redTop = red[i00] * (1f - lfx) + red[i01] * lfx
                    val redBottom = red[i10] * (1f - lfx) + red[i11] * lfx
                    val greenTop = green[i00] * (1f - lfx) + green[i01] * lfx
                    val greenBottom = green[i10] * (1f - lfx) + green[i11] * lfx
                    val blueTop = blue[i00] * (1f - lfx) + blue[i01] * lfx
                    val blueBottom = blue[i10] * (1f - lfx) + blue[i11] * lfx
                    val blurR = ((redTop * (1f - lfy) + redBottom * lfy) * 255f / weight).coerceIn(0f, 255f)
                    val blurG = ((greenTop * (1f - lfy) + greenBottom * lfy) * 255f / weight).coerceIn(0f, 255f)
                    val blurB = ((blueTop * (1f - lfy) + blueBottom * lfy) * 255f / weight).coerceIn(0f, 255f)
                    val mix = backgroundWeight * maxMix
                    val pixel = row[x]
                    outputRow[x] = Color.argb(
                        Color.alpha(pixel),
                        (Color.red(pixel) * (1f - mix) + blurR * mix).roundToInt(),
                        (Color.green(pixel) * (1f - mix) + blurG * mix).roundToInt(),
                        (Color.blue(pixel) * (1f - mix) + blurB * mix).roundToInt()
                    )
                }
                bitmap.setPixels(outputRow, 0, bitmap.width, 0, y, bitmap.width, 1)
            }
        } finally {
            if (lowBitmap !== bitmap && !lowBitmap.isRecycled) lowBitmap.recycle()
        }
    }

    private suspend fun boxBlurChannel(
        channel: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        temp: IntArray
    ) {
        val diameter = radius * 2 + 1
        for (y in 0 until height) {
            currentCoroutineContext().ensureActive()
            val row = y * width
            for (x in 0 until width) {
                var sum = 0
                for (offset in -radius..radius) {
                    sum += channel[row + (x + offset).coerceIn(0, width - 1)]
                }
                temp[row + x] = sum / diameter
            }
        }
        for (y in 0 until height) {
            currentCoroutineContext().ensureActive()
            for (x in 0 until width) {
                var sum = 0
                for (offset in -radius..radius) {
                    sum += temp[(y + offset).coerceIn(0, height - 1) * width + x]
                }
                channel[y * width + x] = sum / diameter
            }
        }
    }

    /** Face bounds are optional: person relighting still works if Play Services has not downloaded the face model. */
    private suspend fun detectFaces(source: Bitmap): List<FaceRegion> {
        val maxSide = 1024
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val input = if (scale < 1f) Bitmap.createScaledBitmap(
            source,
            (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1),
            true
        ) else source
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .build()
        val detector = FaceDetection.getClient(options)
        val closed = AtomicBoolean(false)
        fun closeDetector() { if (closed.compareAndSet(false, true)) detector.close() }
        return try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { closeDetector() }
                detector.process(InputImage.fromBitmap(input, 0))
                    .addOnSuccessListener { results ->
                        try {
                            val regions = results.mapNotNull { face ->
                                val bounds = face.boundingBox
                                val cx = bounds.exactCenterX() / input.width.toFloat()
                                val cy = bounds.exactCenterY() / input.height.toFloat()
                                val hw = bounds.width() / input.width.toFloat() * 0.62f
                                val hh = bounds.height() / input.height.toFloat() * 0.66f
                                if (hw <= 0f || hh <= 0f) null else FaceRegion(
                                    cx.coerceIn(0f, 1f), cy.coerceIn(0f, 1f),
                                    hw.coerceIn(0.01f, 0.30f), hh.coerceIn(0.01f, 0.36f)
                                )
                            }
                            if (continuation.isActive) continuation.resume(regions)
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resume(emptyList())
                        } finally {
                            closeDetector()
                            if (input !== source && !input.isRecycled) input.recycle()
                        }
                    }
                    .addOnFailureListener {
                        if (continuation.isActive) continuation.resume(emptyList())
                        closeDetector()
                        if (input !== source && !input.isRecycled) input.recycle()
                    }
            }
        } catch (_: Exception) {
            closeDetector()
            if (input !== source && !input.isRecycled) input.recycle()
            emptyList()
        }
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
                            val pixelCount = width.toLong() * height.toLong()
                            val buffer = result.buffer.duplicate().order(ByteOrder.nativeOrder())
                            buffer.rewind()
                            // Validate the model output before allocating or reading the mask.
                            // A truncated buffer must never become a mostly-zero subject matte.
                            val validMask = width > 0 && height > 0 &&
                                pixelCount in 1L..Int.MAX_VALUE.toLong() &&
                                buffer.remaining().toLong() >= pixelCount * Float.SIZE_BYTES
                            if (validMask) {
                                val values = FloatArray(pixelCount.toInt())
                                for (i in values.indices) {
                                    values[i] = buffer.float.coerceIn(0f, 1f)
                                }
                                if (continuation.isActive) {
                                    continuation.resume(
                                        MaskData(width, height, softenMask(values, width, height))
                                    )
                                }
                            } else if (continuation.isActive) {
                                continuation.resume(null)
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
