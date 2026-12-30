package com.kajo.otdslr

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * On-device monocular neural depth estimation.
 *
 * MiDaS-small predicts relative inverse depth (not metric distance). The result
 * is cached by SubjectRelight for the selected source image and is used to
 * derive an approximate 3D surface-normal field for the virtual light solver.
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
        val sample = Bitmap.createScaledBitmap(source, INPUT_SIZE, INPUT_SIZE, true)
        var delegate: GpuDelegate? = null
        var interpreter: Interpreter? = null
        try {
            val options = Interpreter.Options().setNumThreads(2)
            try {
                delegate = GpuDelegate(GpuDelegate.Options().setPrecisionLossAllowed(true))
                options.addDelegate(delegate)
                interpreter = Interpreter(model, options)
            } catch (_: Exception) {
                try { delegate?.close() } catch (_: Exception) {}
                delegate = null
                // Use a clean CPU options instance: the failed GPU delegate must
                // not remain attached to the fallback interpreter configuration.
                val cpuOptions = Interpreter.Options().setNumThreads(2).setUseXNNPACK(false)
                interpreter = Interpreter(model, cpuOptions)
            }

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
        } catch (_: Exception) {
            null
        } finally {
            try { interpreter?.close() } catch (_: Exception) {}
            try { delegate?.close() } catch (_: Exception) {}
            if (!sample.isRecycled) sample.recycle()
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
