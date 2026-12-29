package com.kajo.otdslr

/**
 * Builds a camera-look description for future on-device image workflows.
 * This text is guidance only; it does not itself edit or generate an image.
 */
object AiPromptBuilder {
    private const val BASE = """
Edit this photo with a natural, high-end full-frame DSLR photographic finish.
Preserve the person's identity, face shape, facial features, expression, glasses,
hair, clothing, hands, accessories, and every original object exactly as they are.
Improve visible noise carefully, retain real skin texture, keep important details
crisp, balance exposure and white balance, protect highlights, and use natural
contrast. Apply depth-aware background separation only when the subject and depth
are clear; keep edges realistic and never blur foreground objects accidentally.
Do not add, remove, invent, or replace objects. Do not reshape faces or bodies.
Do not turn daytime into night. Avoid plastic skin, halos, artificial sharpening,
oversaturated colors, and fake-looking blur.
"""

    fun build(look: String): String {
        val cameraStyle = when (look.uppercase()) {
            "SONY" -> "Use restrained neutral color, clean detail, and balanced highlight and shadow retention."
            "CANON" -> "Use warm but natural color, lifelike skin tones, and smooth highlight roll-off."
            "LEICA" -> "Use refined cinematic tonality, subtle micro-contrast, dimensional shadows, and restrained color."
            "FUJIFILM" -> "Use organic film-inspired color, gentle highlight roll-off, and nuanced greens and reds."
            else -> "Use a balanced, natural full-frame DSLR look with realistic color and tonal depth."
        }
        return BASE.trimIndent() + "\n\nCamera character: " + cameraStyle
    }
}
