package com.kajo.otdslr

/** Builds a camera-aware prompt for external AI image editors. */
object AiPromptBuilder {
    fun build(look: String): String {
        val cameraStyle = when (look.uppercase()) {
            "SONY" -> """
                SONY-INSPIRED FULL-FRAME CHARACTER: clean neutral color science,
                excellent highlight retention, crisp but natural fine detail,
                controlled saturation, realistic skin tones and balanced shadows.
            """.trimIndent()
            "CANON" -> """
                CANON-INSPIRED FULL-FRAME CHARACTER: gently warm color, natural
                flattering skin tones, soft highlight roll-off, rich but believable
                reds, smooth tonal transitions and refined contrast.
            """.trimIndent()
            "LEICA" -> """
                LEICA-INSPIRED FULL-FRAME CHARACTER: refined cinematic tonality,
                precise micro-contrast, deep detailed shadows, elegant restrained
                color, nuanced reds and warm highlights, dimensional subject detail.
            """.trimIndent()
            "FUJIFILM" -> """
                FUJIFILM-INSPIRED FILM CHARACTER: organic film-like color, gentle
                highlight roll-off, nuanced greens and reds, softly warm midtones,
                rich controlled color separation and subtle analog-inspired texture.
            """.trimIndent()
            else -> """
                DSLR AUTO CHARACTER: balanced full-frame photographic rendering,
                natural skin tones, clean neutral color, preserved highlight and
                shadow detail, realistic contrast and subtle warmth.
            """.trimIndent()
        }

        return """
            Edit the provided photo into a realistic nighttime photograph captured
            with a professional full-frame DSLR camera and a 50mm f/1.8 prime lens.

            Preserve the exact identity and appearance of every person. Keep faces,
            facial structure, expressions, eyes, glasses, hair, clothing, accessories,
            hands, and all existing objects exactly as they are in the source image.
            Preserve the drink glass and its contents exactly. Do not beautify,
            reshape, replace, invent, remove, or reposition anything.

            Improve low-light image quality with natural noise reduction while
            preserving authentic skin texture and fine details. Keep the main
            subject's face in precise focus with realistic photographic detail.
            AUTOMATIC DEPTH AND BOKEH ANALYSIS: inspect the actual photo before
            applying any background blur. Identify the primary subject (person,
            animal, vehicle, product, or other clearly intended focal subject) and
            estimate natural foreground/background depth from visible scene cues.
            If the subject is clearly separated from the background and blur would
            improve the photograph, apply subtle, gradual, realistic lens bokeh only
            to the background while preserving the entire subject and fine edge
            details. If the image is a landscape, architecture, group scene, flat
            document, already-blurred photo, or has uncertain subject boundaries,
            keep the scene naturally sharp and do not force portrait blur. Never
            invent depth, obscure important objects, blur faces or hair, or create
            cutout halos. Adapt blur amount to the scene rather than using a fixed
            strength. Use subtly warm cinematic nighttime white balance, clean
            contrast, controlled highlights, detailed shadows, and a very subtle vignette.

            $cameraStyle

            The result must look like a genuine photograph, not an illustration,
            beauty filter, CGI render, or synthetic AI portrait. Avoid plastic skin,
            excessive sharpening, oversaturated colors, fake lens artifacts,
            exaggerated blur, and artificial HDR.

            STRICT PRESERVATION: do not change facial identity, face shape, expression,
            glasses, clothing, body proportions, pose, background layout, or scene
            contents. Do not add, remove, duplicate, or alter any object. Only improve
            photographic rendering, low-light clarity, depth separation, and color.
        """.trimIndent()
    }
}
