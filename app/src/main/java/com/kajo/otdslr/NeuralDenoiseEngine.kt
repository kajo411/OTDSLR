package com.kajo.otdslr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/**
 * Optional on-device neural denoiser.
 *
 * Model contract: NAFNet SIDD width-32 ONNX, input/output float32 NCHW RGB
 * [1,3,768,768], normalized to [0,1]. The model is intentionally not bundled
 * until its exact binary, checksum and redistribution provenance are pinned.
 * When absent, AICoreEngine uses the deterministic adaptive fallback.
 */
object NeuralDenoiseEngine {
    private const val MODEL_NAME = "otdslr_nafnet_sidd.onnx"
    private const val TILE = 768
    private const val CONTEXT = 64
    private const val CORE = TILE - CONTEXT * 2

    @Volatile private var session: OrtSession? = null
    @Volatile private var environment: OrtEnvironment? = null
    @Volatile private var modelStatus: String = "Neural model not installed"

    fun initialize(context: Context) {
        if (session != null) return
        synchronized(this) {
            if (session != null) return
            val modelFile = File(context.filesDir, "models/$MODEL_NAME")
            if (!modelFile.isFile || modelFile.length() < 1024L) {
                modelStatus = "Neural model unavailable; adaptive fallback active"
                return
            }
            try {
                val env = OrtEnvironment.getEnvironment()
                val options = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setInterOpNumThreads(1)
                }
                environment = env
                session = env.createSession(modelFile.absolutePath, options)
                modelStatus = "NAFNet SIDD neural model ready"
                options.close()
            } catch (error: Exception) {
                modelStatus = "Neural model load failed: ${error.javaClass.simpleName}"
                session = null
            }
        }
    }

    fun status(): String = modelStatus
    fun isAvailable(): Boolean = session != null

    /**
     * Processes full-resolution images in overlapping-context tiles.
     * Returns null when no validated model is installed so callers can fall back.
     */
    fun process(
        source: Bitmap,
        strength: Float,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): AdaptiveDenoiseEngine.Result? {
        require(!source.isRecycled) { "Source bitmap has been recycled" }
        val activeSession = session ?: return null
        val env = environment ?: return null
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val input = FloatArray(3 * TILE * TILE)
        var tileCount = 0
        val totalTiles = ((source.width + CORE - 1) / CORE) *
            ((source.height + CORE - 1) / CORE)
        val amount = strength.coerceIn(0f, 1f)

        try {
            var coreY = 0
            while (coreY < source.height) {
                val coreHeight = minOf(CORE, source.height - coreY)
                var coreX = 0
                while (coreX < source.width) {
                    val coreWidth = minOf(CORE, source.width - coreX)
                    val tilePixels = IntArray(TILE * TILE)
                    for (y in 0 until TILE) {
                        val sy = (coreY + y - CONTEXT).coerceIn(0, source.height - 1)
                        val sourceX = (coreX - CONTEXT).coerceAtLeast(0)
                        val leftPad = (CONTEXT - coreX).coerceAtLeast(0)
                        val validWidth = minOf(TILE - leftPad, source.width - sourceX)
                            .coerceAtLeast(1)
                        source.getPixels(
                            tilePixels, y * TILE + leftPad, TILE,
                            sourceX, sy, validWidth, 1
                        )
                        val leftEdge = tilePixels[y * TILE + leftPad]
                        for (x in 0 until leftPad) tilePixels[y * TILE + x] = leftEdge
                        val rightStart = leftPad + validWidth
                        val rightEdge = tilePixels[y * TILE + rightStart - 1]
                        for (x in rightStart until TILE) tilePixels[y * TILE + x] = rightEdge
                    }
                    for (y in 0 until TILE) {
                        for (x in 0 until TILE) {
                            val color = tilePixels[y * TILE + x]
                            val index = y * TILE + x
                            input[index] = Color.red(color) / 255f
                            input[TILE * TILE + index] = Color.green(color) / 255f
                            input[2 * TILE * TILE + index] = Color.blue(color) / 255f
                        }
                    }

                    val tensor = OnnxTensor.createTensor(
                        env, FloatBuffer.wrap(input), longArrayOf(1, 3, TILE.toLong(), TILE.toLong())
                    )
                    val result = try {
                        activeSession.run(mapOf(activeSession.inputNames.first() to tensor))
                    } finally {
                        tensor.close()
                    }
                    try {
                        @Suppress("UNCHECKED_CAST")
                        val planes = result[0].value as Array<Array<Array<FloatArray>>>
                        val pixels = IntArray(coreWidth * coreHeight)
                        for (y in 0 until coreHeight) {
                            for (x in 0 until coreWidth) {
                                val tx = x + CONTEXT
                                val ty = y + CONTEXT
                                val original = tilePixels[ty * TILE + tx]
                                val r = planes[0][0][ty][tx].coerceIn(0f, 1f)
                                val g = planes[0][1][ty][tx].coerceIn(0f, 1f)
                                val b = planes[0][2][ty][tx].coerceIn(0f, 1f)
                                val mix = amount
                                val outR = (Color.red(original) / 255f * (1f - mix) + r * mix)
                                val outG = (Color.green(original) / 255f * (1f - mix) + g * mix)
                                val outB = (Color.blue(original) / 255f * (1f - mix) + b * mix)
                                pixels[y * coreWidth + x] = Color.argb(
                                    Color.alpha(original),
                                    (outR * 255f).roundToInt().coerceIn(0, 255),
                                    (outG * 255f).roundToInt().coerceIn(0, 255),
                                    (outB * 255f).roundToInt().coerceIn(0, 255)
                                )
                            }
                        }
                        output.setPixels(pixels, 0, coreWidth, coreX, coreY, coreWidth, coreHeight)
                    } finally {
                        result.close()
                    }

                    tileCount++
                    onProgress(
                        tileCount.toFloat() / totalTiles.coerceAtLeast(1),
                        "NAFNet neural denoise: tile $tileCount/$totalTiles"
                    )
                    coreX += CORE
                }
                coreY += CORE
            }
            val report = AdaptiveDenoiseEngine.Report(
                noiseEstimate = 0f,
                luminanceStrength = amount,
                chromaStrength = amount,
                edgeProtection = 0f,
                highNoiseRegionRatio = 0f,
                detailRecovery = 0f,
                analyzedRegions = tileCount,
                engineName = "NAFNet SIDD neural"
            )
            return AdaptiveDenoiseEngine.Result(output, report)
        } catch (error: Exception) {
            if (!output.isRecycled) output.recycle()
            modelStatus = "Neural inference failed: ${error.javaClass.simpleName}"
            return null
        }
    }
}
