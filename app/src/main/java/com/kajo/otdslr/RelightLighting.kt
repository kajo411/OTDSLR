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
        red: Float,
        green: Float,
        blue: Float,
        output: FloatArray
    ) {
        val subject = smooth(subjectMask)
        val background = 1f - subject

        // Approximate a surface normal from the scene's smoothed luminance slope.
        // A future learned normal map can feed the same nx/ny/nz values directly.
        var nx = -gradientX * 1.8f
        var ny = -gradientY * 1.8f
        var nz = 1f
        val normalLength = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(0.001f)
        nx /= normalLength
        ny /= normalLength
        nz /= normalLength

        val radius = 0.20f + softness * 0.62f
        val key = pointLight(x, y, keyX, keyY, radius, falloff) * 0.62f
        // A broad, weaker fill opposite the key keeps shadow detail without flattening it.
        val fillX = (1f - keyX).coerceIn(0.04f, 0.96f)
        val fillY = (keyY + 0.12f).coerceIn(0.06f, 0.94f)
        val fill = pointLight(x, y, fillX, fillY, radius * 1.42f, falloff * 0.72f) * 0.24f
        // A restrained upper rim gives hair and shoulders separation from the background.
        val rim = pointLight(x, y, keyX, 0.06f, radius * 0.76f, falloff * 0.9f) * 0.14f

        fun diffuse(lx: Float, ly: Float, lz: Float): Float {
            val length = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
            return ((nx * lx + ny * ly + nz * lz) / length).coerceIn(0.12f, 1f)
        }

        val keyDiffuse = diffuse(keyX - x, keyY - y, 0.72f)
        val fillDiffuse = diffuse(fillX - x, fillY - y, 0.92f)
        val rimDiffuse = diffuse(keyX - x, 0.06f - y, 0.58f)

        val shadowWeight = (1f - smoothRange(0.18f, 0.78f, luminance))
        val highlightProtection = 1f - smoothRange(0.72f, 0.985f, luminance)
        val localNeed = (0.58f - localLuminance).coerceIn(0f, 0.55f)
        val ambient = (0.035f + ambientBalance * 0.12f + localNeed * 0.10f)

        // Subject and background are lit independently: background gets only a
        // low-energy ambient/key spill, while the detected subject receives key/fill/rim.
        val subjectEnergy = subject * (
            key * keyDiffuse + fill * fillDiffuse + rim * rimDiffuse * 0.58f
        )
        val backgroundEnergy = background * (
            key * 0.12f + fill * 0.07f + ambient * 0.30f
        )
        val energy = (strength * (subjectEnergy + backgroundEnergy + ambient * subject * 0.55f) *
            (0.42f + shadowWeight * 0.58f) * highlightProtection).coerceIn(0f, 0.82f)

        // Slightly warm key, neutral fill, and cool-neutral rim. The tint is subtle
        // and scales with light energy so skin does not receive a painted color cast.
        val warmKey = key * keyDiffuse * subject * strength * 0.035f
        val coolRim = rim * rimDiffuse * subject * strength * 0.018f
        val gain = 1f + energy
        output[0] = (red * gain + red * warmKey - red * coolRim * 0.20f).coerceIn(0f, 255f)
        output[1] = (green * gain + green * warmKey * 0.36f + green * coolRim * 0.06f).coerceIn(0f, 255f)
        output[2] = (blue * gain - blue * warmKey * 0.24f + blue * coolRim).coerceIn(0f, 255f)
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
