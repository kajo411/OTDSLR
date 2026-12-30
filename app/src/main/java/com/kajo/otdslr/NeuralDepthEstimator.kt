package com.kajo.otdslr

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * On-device monocular depth estimation using MiDaS-small.
 *
 * CPU-only execution is intentional for compatibility: GPU delegates can fail
 * below the managed runtime on some Android GPU/driver combinations and take
 * down the entire app process. Depth is optional; Harsh Flash has a 2D fallback.
 */
internal object NeuralDepthEstimator {
    private const val MODEL_NAME = "midas_small_256_fp16.tflite"
    private const val MODEL_URL =
        "https://huggingface.co/litert-community/MiDaS-small/resolve/main/midas_small_256_fp16.tflite"
    private const val INPUT_SIZE = 256
    private const val MIN_MODEL_BYTES = 20L * 1024L * 1024L

    data class DepthMap(val width: Int, val height: Int, val values: FloatArray)

    suspend fun estimate(context: Context, source: Bitmap): DepthMap? = withContext(Dispatchers.IO) {
        if (source.isRecycled) return@withContext null
        val model = obtainModel(context) ?: return@withContext null
        var sample: Bitmap? = null
        var interpreter: Interpreter? = null
        try {
            sample = Bitmap.createScaledBitmap(source, INPUT_SIZE, INPUT_SIZE, true)
            // Avoid GPU delegate initialization entirely. XNNPACK stays enabled
            // by the interpreter default and uses a bounded number of threads.
            val options = Interpreter.Options().setNumThreads(2)
            interpreter = Interpreter(model, options)

            val input = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3 * 4)
                .order(ByteOrder.nativeOrder())
            val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
            sample.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
            val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
            val std = floatArrayOf(0.229f, 0.224f, 0.225f)
            for (pixel in pixels) {
                input.putFloat(((pixel shr 16 and 0xff) / 255f - mean[0]) / std[0])
                input.putFloat(((pixel shr 8 and 0xff) / 255f - mean[1]) / std[1])
                input.putFloat(((pixel and 0xff) / 255f - mean[2]) / std[2])
            }
            input.rewind()
            val outputBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 4)
                .order(ByteOrder.nativeOrder())
            interpreter.run(input, outputBuffer)
            outputBuffer.rewind()
            val raw = FloatArray(INPUT_SIZE * INPUT_SIZE)
            for (i in raw.indices) raw[i] = outputBuffer.float
            var minValue = Float.POSITIVE_INFINITY
            var maxValue = Float.NEGATIVE_INFINITY
            for (value in raw) {
                if (value.isFinite()) {
                    minValue = kotlin.math.min(minValue, value)
                    maxValue = max(maxValue, value)
                }
            }
            if (!minValue.isFinite() || !maxValue.isFinite() || maxValue - minValue < 1e-5f)
                return@withContext null
            val range = maxValue - minValue
            val normalized = FloatArray(raw.size) { i ->
                if (raw[i].isFinite()) ((raw[i] - minValue) / range).coerceIn(0f, 1f) else 0.5f
            }
            DepthMap(INPUT_SIZE, INPUT_SIZE, normalized)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            // Depth inference is an enhancement, never a prerequisite for flash.
            null
        } finally {
            try { interpreter?.close() } catch (_: Throwable) {}
            sample?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun obtainModel(context: Context): File? {
        val target = File(context.filesDir, MODEL_NAME)
        if (target.exists() && target.length() >= MIN_MODEL_BYTES) return target
        val partial = File(context.filesDir, "$MODEL_NAME.part")
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                requestMethod = "GET"
            }
            connection.connect()
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output -> input.copyTo(output, 128 * 1024) }
            }
            if (partial.length() < MIN_MODEL_BYTES) {
                partial.delete()
                return null
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            target.takeIf { it.exists() && it.length() >= MIN_MODEL_BYTES }
        } catch (_: Exception) {
            partial.delete()
            null
        } finally {
            connection?.disconnect()
        }
    }
}
