package com.kajo.otdslr

/** Builds a camera-aware prompt for external AI image editors. */
object AiPromptBuilder {
    fun build(look: String): String {
        val cameraStyle = when (look.uppercase()) {
            "SONY" -> """
                SONY-INSPIRED FULL-FRAME CHARACTER: neutral, accurate color, strong highlight
                and shadow retention, high resolving detail without brittle sharpening,
                clean low-light tonality, restrained saturation, realistic skin tones
                and precise subject rendering.
            """.trimIndent()
            "CANON" -> """
                CANON-INSPIRED FULL-FRAME CHARACTER: naturally warm yet accurate color, lifelike
                skin tones, smooth highlight roll-off, rich but believable reds, gentle
                tonal transitions and pleasing contrast.
            """.trimIndent()
            "LEICA" -> """
                LEICA-INSPIRED FULL-FRAME CHARACTER: refined tonal separation, crisp natural
                micro-contrast, dimensional midtones, deep but detailed shadows,
                restrained color, nuanced reds and elegant highlight rendering.
            """.trimIndent()
            "FUJIFILM" -> """
                FUJIFILM-INSPIRED FILM CHARACTER: organic film-inspired color, gentle highlight
                roll-off, nuanced greens and reds, soft midtones, controlled color
                separation and fine restrained photographic grain.
            """.trimIndent()
            else -> """
                DSLR AUTO CHARACTER: balanced full-frame photographic rendering, accurate natural
                skin tones, clean color, smooth highlight roll-off, detailed shadows,
                realistic contrast and scene-appropriate white balance.
            """.trimIndent()
        }

        return """
            Professionally re-render this exact photograph to the visual quality and
            optical character of a premium full-frame DSLR or professional mirrorless
            camera with a high-quality 50mm prime lens. Treat the supplied image as
            the immutable source of truth. Match its actual scene, time of day,
            lighting direction, environment, framing, and intended subject; do not
            turn a daytime photo into a night scene or change the weather or setting.

            FULL-FRAME IMAGE QUALITY:
            - Recover and preserve real detail already present in the source. Apply
              careful, content-aware noise reduction, especially in dark areas,
              without waxy skin, smeared textures, or loss of fine hair and fabric.
            - Render fine detail with natural lens-like acuity and restrained
              micro-contrast. Avoid halos, crunchy edges, fake pores, invented
              textures, aggressive clarity, and oversharpening.
            - Balance exposure with smooth highlight roll-off and open but natural
              shadows. Preserve texture in bright lights, skin, white clothing,
              dark hair, and night backgrounds wherever source information exists.
              Never claim to recover detail that is completely clipped or absent.
            - Produce natural, accurate color with scene-appropriate white balance,
              realistic skin tones, nuanced midtones, clean color separation, and
              rich but controlled blacks. Avoid excessive saturation and generic
              orange-teal grading.
            - Keep optical rendering believable: natural contrast, subtle depth
              separation, smooth out-of-focus transitions, and no artificial lens
              flares, fake vignettes, or obvious computational artifacts.

            AUTOMATIC SCENE, SUBJECT, AND DEPTH ANALYSIS:
            Analyze the photo before editing. Detect whether it is a portrait,
            people/group, pet, object, food, vehicle, architecture, landscape, or
            general scene. Identify the true focal subject and preserve important
            secondary subjects. Estimate depth only from visible perspective,
            occlusion, focus, and scene cues.
            Simulate the optical depth of field of a full-frame 50mm f/1.8 lens only
            when it fits the composition. For a clearly isolated subject, use
            gradual realistic background defocus and natural bokeh highlights,
            with smooth transitions and accurate hair, glasses, clothing, and object
            edges. The subject and all important people must remain sharp. For
            landscapes, architecture, groups, documents, already blurred scenes,
            or uncertain depth boundaries, retain appropriate scene-wide sharpness
            instead of forcing portrait blur. Adapt blur to subject distance and
            scene depth; never apply a uniform blur mask or cutout effect.

            IDENTITY AND CONTENT PRESERVATION:
            Preserve every person's exact identity, facial structure, expression,
            eyes, gaze, glasses, hair, skin tone, age appearance, clothing, pose,
            body proportions, hands, and accessories. Preserve every object,
            background element, sign, text, and the original composition exactly.
            Do not add, remove, duplicate, replace, redesign, or reposition anything.
            Do not beautify or reshape faces or bodies. Do not generate a different
            face or hallucinate details. If a detail is unclear, keep it faithful
            rather than inventing it.

            CAMERA CHARACTER:
            \${cameraStyle}
            Apply the selected camera-inspired rendering as a restrained color and
            tonal treatment, not as a filter that overrides scene realism.

            FINAL QUALITY STANDARD:
            The finished image should resemble a well-exposed professional full-frame
            photograph: clean but authentic low-light detail, smooth tonal gradation,
            believable optical depth, natural skin texture, realistic color, and
            polished yet photographic contrast. It must remain recognizably the same
            photograph and must not look like CGI, illustration, a beauty filter, or
            an obviously AI-generated image. Prioritize fidelity over dramatic effects.
        """.trimIndent()
    }
}
