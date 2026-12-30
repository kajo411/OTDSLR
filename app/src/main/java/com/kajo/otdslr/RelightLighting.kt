package com.kajo.otdslr

import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Spatial relighting approximation with independent subject/background response.
 *
 * The current app has a reliable person-confidence mask but no trained monocular
 * depth or surface-normal model bundled yet. Surface orientation below is therefore
 * estimated conservatively from the low-resolution luminance field; it is not
 * presented as a true neural normal map. The API is designed so a real depth/normal
 * provider can replace these estimates without changing the renderer.
 */
internal object RelightLighting {
    private const val LINEAR_LUT_MAX = 4096
    private val SRGB_TO_LINEAR = FloatArray(256) { index ->
        val value = index / 255f
        if (value <= 0.04045f) value / 12.92f
        else (((value + 0.055f) / 1.055f).toDouble().pow(2.4)).toFloat()
    }
    private val LINEAR_TO_SRGB = IntArray(LINEAR_LUT_MAX + 1) { index ->
        val value = index.toFloat() / LINEAR_LUT_MAX
        val srgb = if (value <= 0.0031308f) value * 12.92f
        else (1.055 * value.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
        (srgb * 255f).roundToInt().coerceIn(0, 255)
    }
    fun shade(
        x: Float,
        y: Float,
        luminance: Float,
        localLuminance: Float,
        gradientX: Float,
        gradientY: Float,
        subjectMask: Float,
        strength: Float,
        keyX: Float,
        keyY: Float,
        softness: Float,
        falloff: Float,
        ambientBalance: Float,
        backgroundDimAmount: Float = 0.065f,
        directFlash: Boolean = false,
        aiFlash: Boolean = false,
        red: Float,
        green: Float,
        blue: Float,
        output: FloatArray
    ) {
        val subject = smooth(subjectMask)
        val background = 1f - subject
        var nx = -gradientX * 1.15f
        var ny = -gradientY * 1.15f
        var nz = 1f
        val normalLength = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(0.001f)
        nx /= normalLength
        ny /= normalLength
        nz /= normalLength

        val radius = 0.24f + softness * 0.66f
        val key = pointLight(x, y, keyX, keyY, radius, falloff) * 0.34f
        val fillX = (1f - keyX).coerceIn(0.04f, 0.96f)
        val fillY = (keyY + 0.12f).coerceIn(0.06f, 0.94f)
        val fill = pointLight(x, y, fillX, fillY, radius * 1.45f, falloff * 0.72f) * 0.12f
        val rim = pointLight(x, y, keyX, 0.06f, radius * 0.82f, falloff * 0.9f) * 0.045f

        fun diffuse(lx: Float, ly: Float, lz: Float): Float {
            val length = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
            return ((nx * lx + ny * ly + nz * lz) / length).coerceIn(0.20f, 1f)
        }

        val keyDiffuse = diffuse(keyX - x, keyY - y, 0.72f)
        val fillDiffuse = diffuse(fillX - x, fillY - y, 0.92f)
        val rimDiffuse = diffuse(keyX - x, 0.06f - y, 0.58f)
        val shadowWeight = 1f - smoothRange(0.12f, 0.62f, luminance)
        val highlightProtection = 1f - smoothRange(0.58f, 0.88f, luminance)
        val localNeed = (0.48f - localLuminance).coerceIn(0f, 0.34f)
        val ambient = 0.008f + ambientBalance * 0.025f + localNeed * 0.035f
        val directional = subject * (key * keyDiffuse + fill * fillDiffuse + rim * rimDiffuse * 0.35f)
        val spill = background * (key * 0.012f + fill * 0.008f)
        // A direct on-camera flash is close to the lens axis. Unlike a studio
        // key light, its illumination across a portrait is broad and nearly
        // frontal; model it as a neutral flash contribution in linear light.
        // The subject matte gates the flash, while a luminance roll-off protects
        // already-bright skin, white clothing and specular highlights.
        if (directFlash) {
            if (aiFlash) {
                // Dedicated semantic subject-aware flash; no face replacement is performed.
                val highlightGuard = 1f - smoothRange(0.56f, 0.90f, luminance) * 0.92f
                val shadowLift = 0.58f + shadowWeight * 0.42f
                val localNeed = (0.50f - localLuminance).coerceIn(0f, 0.34f)
                val energy = (strength.coerceIn(0f, 1f) *
                    (0.018f + shadowLift * 0.050f + localNeed * 0.018f) *
                    highlightGuard).coerceIn(0f, 0.062f)
                val shape = (1f - gradientX * 0.10f - gradientY * 0.08f).coerceIn(0.94f, 1.06f)
                val lr = SRGB_TO_LINEAR[red.toInt().coerceIn(0, 255)]
                val lg = SRGB_TO_LINEAR[green.toInt().coerceIn(0, 255)]
                val lb = SRGB_TO_LINEAR[blue.toInt().coerceIn(0, 255)]
                val litR = (lr + energy * shape).coerceIn(0f, 1f)
                val litG = (lg + energy * shape * 0.985f).coerceIn(0f, 1f)
                val litB = (lb + energy * shape * 0.955f).coerceIn(0f, 1f)
                // Leica-inspired tone: warm controlled highlights and cool restrained shadows.
                val highlightTone = smoothRange(0.40f, 0.86f, luminance) * highlightGuard
                val shadowTone = (1f - smoothRange(0.16f, 0.56f, luminance)) * 0.45f
                val warm = highlightTone * energy * 0.20f
                val cool = shadowTone * 0.0022f
                val gradedR = (litR + warm * 0.72f - cool * 0.18f).coerceIn(0f, 1f)
                val gradedG = (litG + warm * 0.18f).coerceIn(0f, 1f)
                val gradedB = (litB - warm * 0.30f + cool).coerceIn(0f, 1f)
                val outR = LINEAR_TO_SRGB[(gradedR * LINEAR_LUT_MAX).roundToInt()]
                val outG = LINEAR_TO_SRGB[(gradedG * LINEAR_LUT_MAX).roundToInt()]
                val outB = LINEAR_TO_SRGB[(gradedB * LINEAR_LUT_MAX).roundToInt()]
                val blend = subject.coerceIn(0f, 1f)
                output[0] = (red + (outR - red) * blend).coerceIn(0f, 255f)
                output[1] = (green + (outG - green) * blend).coerceIn(0f, 255f)
                output[2] = (blue + (outB - blue) * blend).coerceIn(0f, 255f)
                return
            }
            // Keep the ambient frame intact: strong subject/background separation
            // from a single-image matte tends to look like a cut-out, not flash.
            // A restrained, neutral frontal lift with a gentle highlight knee is
            // more convincing than a large exposure jump or aggressive contrast.
            val highlightGuard = 1f - smoothRange(0.62f, 0.92f, luminance) * 0.88f
            val shadowLift = 0.55f + shadowWeight * 0.45f
            val flashEnergy = (strength.coerceIn(0f, 1f) *
                (0.012f + shadowLift * 0.045f) * highlightGuard).coerceIn(0f, 0.048f)
            val contrast = 1f + strength.coerceIn(0f, 1f) * 0.035f
            val pivot = 0.18f

            val linearR = SRGB_TO_LINEAR[red.toInt().coerceIn(0, 255)]
            val linearG = SRGB_TO_LINEAR[green.toInt().coerceIn(0, 255)]
            val linearB = SRGB_TO_LINEAR[blue.toInt().coerceIn(0, 255)]
            val flashedR = ((linearR + flashEnergy - pivot) * contrast + pivot).coerceIn(0f, 1f)
            val flashedG = ((linearG + flashEnergy - pivot) * contrast + pivot).coerceIn(0f, 1f)
            val flashedB = ((linearB + flashEnergy - pivot) * contrast + pivot).coerceIn(0f, 1f)
            val subjectR = LINEAR_TO_SRGB[(flashedR * LINEAR_LUT_MAX).roundToInt()]
            val subjectG = LINEAR_TO_SRGB[(flashedG * LINEAR_LUT_MAX).roundToInt()]
            val subjectB = LINEAR_TO_SRGB[(flashedB * LINEAR_LUT_MAX).roundToInt()]

            // The matte only controls a very gentle transition at the subject
            // boundary; do not darken the background or create a visible halo.
            val blend = subject.coerceIn(0f, 1f)
            output[0] = (red + (subjectR - red) * blend).coerceIn(0f, 255f)
            output[1] = (green + (subjectG - green) * blend).coerceIn(0f, 255f)
            output[2] = (blue + (subjectB - blue) * blend).coerceIn(0f, 255f)
            return
        }

        val backgroundBrightness = smoothRange(0.14f, 0.72f, localLuminance)
        val backgroundShadowGuard = smoothRange(0.055f, 0.24f, luminance)
        val backgroundHighlightGuard = 1f - smoothRange(0.78f, 0.98f, luminance) * 0.72f
        val dimRequest = backgroundDimAmount.coerceIn(0f, 0.50f)
        val backgroundDim = (background * dimRequest * backgroundBrightness *
            backgroundShadowGuard * backgroundHighlightGuard *
            (0.72f + strength.coerceIn(0f, 1f) * 0.28f))
            .coerceIn(0f, dimRequest)
        val backgroundGain = 1f - backgroundDim

        val energy = (strength * (directional + spill + ambient * subject) *
            (0.18f + shadowWeight * 0.82f) * highlightProtection).coerceIn(0f, 0.22f)
        val warmKey = key * keyDiffuse * subject * strength * 0.012f
        val coolRim = rim * rimDiffuse * subject * strength * 0.006f
        val gain = 1f + energy
        val subjectRed = red * gain + red * warmKey - red * coolRim * 0.20f
        val subjectGreen = green * gain + green * warmKey * 0.36f + green * coolRim * 0.06f
        val subjectBlue = blue * gain - blue * warmKey * 0.24f + blue * coolRim
        output[0] = (subjectRed * subject + red * background * backgroundGain).coerceIn(0f, 255f)
        output[1] = (subjectGreen * subject + green * background * backgroundGain).coerceIn(0f, 255f)
        output[2] = (subjectBlue * subject + blue * background * backgroundGain).coerceIn(0f, 255f)
    }

    private fun pointLight(x: Float, y: Float, lx: Float, ly: Float, radius: Float, falloff: Float): Float {
        val dx = (x - lx) / radius.coerceAtLeast(0.05f)
        val dy = (y - ly) / (radius * 1.12f).coerceAtLeast(0.05f)
        return exp(-(0.55f + falloff * 2.2f) * (dx * dx + dy * dy)).coerceIn(0f, 1f)
    }

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun smoothRange(low: Float, high: Float, value: Float): Float {
        val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
