package com.kajo.otdslr

/** Builds the natural DSLR-style editing prompt used by OTDSLR. */
object AiPromptBuilder {
    fun build(look: String): String {
        val cameraStyle = when (look.uppercase()) {
            "SONY" -> """
                Sony-inspired rendering: clean neutral colors, excellent highlight
                retention, detailed shadows, crisp but natural focus, realistic skin.
            """.trimIndent()
            "CANON" -> """
                Canon-inspired rendering: gently warm natural colors, lifelike skin,
                soft highlight roll-off, pleasing contrast and believable reds.
            """.trimIndent()
            "LEICA" -> """
                Leica-inspired rendering: refined cinematic tonality, natural
                micro-contrast, dimensional shadows, restrained elegant colors.
            """.trimIndent()
            "FUJIFILM" -> """
                Fujifilm-inspired rendering: organic film-like colors, gentle
                highlight roll-off, nuanced greens and reds, subtle film character.
            """.trimIndent()
            else -> """
                Professional full-frame DSLR rendering: balanced natural colors,
                realistic skin tones, clean contrast and detailed highlights/shadows.
            """.trimIndent()
        }

        return """
            Edit this photo to look like a beautiful, professionally captured
            full-frame DSLR photograph using a 50mm f/1.8 lens. Aim for the same
            natural, polished, realistic photographic result as a high-quality
            professional AI photo edit, not an obvious filter.

            Preserve the original person and scene faithfully. Keep the face,
            identity, facial structure, expression, eyes, glasses, hair, clothing,
            accessories, pose, hands, and every important object exactly the same.
            Do not add, remove, replace, duplicate, or reposition anything.

            Improve low-light noise and image clarity while keeping natural skin
            texture. Make the main subject's face the crisp focus point. Give the
            background a soft, beautiful, realistic optical bokeh, like a real
            full-frame 50mm f/1.8 lens, with smooth gradual blur and natural light
            circles where appropriate. Automatically inspect the photo first:
            apply background bokeh only when a clear main subject and believable
            depth separation exist. Keep landscapes, architecture, group scenes,
            and uncertain scenes naturally sharp rather than forcing portrait blur.
            Never blur the subject, hair, glasses, or important objects; avoid
            cutout edges and artificial blur halos.

            Use slightly warm cinematic color when it suits the lighting, clean
            contrast, natural skin tones, controlled highlights, detailed shadows,
            and a very subtle vignette. Preserve the actual time of day, lighting,
            and atmosphere of the original photo. Do not turn a daytime scene into
            night or change the environment.

            ${cameraStyle}

            Make the result look like a real photograph from a premium camera:
            naturally sharp on the subject, smooth and realistic background
            separation, pleasing depth, clean low-light rendering, lifelike skin,
            and rich but believable colors. Avoid plastic skin, excessive
            sharpening, oversaturation, fake HDR, CGI appearance, or heavy filters.
            Do not change face shape or body proportions. Do not invent missing
            details; prioritize a beautiful result while keeping the original
            photo recognizable and authentic.
        """.trimIndent()
    }
}
