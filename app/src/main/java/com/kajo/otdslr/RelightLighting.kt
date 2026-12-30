package com.kajo.otdslr

import kotlin.math.exp
import kotlin.math.sqrt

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
        val energy = if (directFlash) {
            // Direct on-camera flash is close to the optical axis: use a broad,
            // frontal subject-only pulse instead of a soft spatial spotlight.
            // Shadow-biased energy lifts underexposed subject tones while a
            // highlight roll-off protects reflective skin and bright clothing.
            val flashHighlightGuard = 1f - smoothRange(0.68f, 0.96f, luminance) * 0.84f
            (subject * strength * (0.22f + shadowWeight * 0.20f) * flashHighlightGuard)
                .coerceIn(0f, 0.34f)
        } else {
            (strength * (directional + spill + ambient * subject) *
                (0.18f + shadowWeight * 0.82f) * highlightProtection).coerceIn(0f, 0.22f)
        }

        // Subtle ambient pull-down creates the subject/background separation
        // of a balanced fill-flash exposure. It only affects confident
        // background pixels and brighter ambient regions; dark backgrounds
        // and the subject mask are protected to avoid crushed shadows/halos.
        val backgroundBrightness = smoothRange(0.14f, 0.72f, localLuminance)
        val backgroundShadowGuard = smoothRange(0.055f, 0.24f, luminance)
        val backgroundHighlightGuard = 1f - smoothRange(0.78f, 0.98f, luminance) * 0.72f
        // Strong profile can reach a 50% background exposure reduction, but
        // only on confident background pixels with sufficient ambient light.
        // Feathered subject confidence protects hair and silhouette boundaries.
        val dimRequest = backgroundDimAmount.coerceIn(0f, 0.50f)
        val backgroundDim = (background * dimRequest * backgroundBrightness *
            backgroundShadowGuard * backgroundHighlightGuard *
            (0.72f + strength.coerceIn(0f, 1f) * 0.28f))
            .coerceIn(0f, dimRequest)

        val warmKey = if (directFlash) 0f else key * keyDiffuse * subject * strength * 0.012f
        val coolRim = if (directFlash) 0f else rim * rimDiffuse * subject * strength * 0.006f
        val gain = 1f + energy
        val backgroundGain = 1f - backgroundDim
        // A restrained subject-only contrast bump reproduces the punchy,
        // hard-edged tonal character of a small direct flash source.
        val flashContrast = if (directFlash) 1f + strength * 0.13f else 1f
        val subjectRed = ((red * gain + red * warmKey - red * coolRim * 0.20f - 112f) * flashContrast + 112f)
        val subjectGreen = ((green * gain + green * warmKey * 0.36f + green * coolRim * 0.06f - 112f) * flashContrast + 112f)
        val subjectBlue = ((blue * gain - blue * warmKey * 0.24f + blue * coolRim - 112f) * flashContrast + 112f)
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
