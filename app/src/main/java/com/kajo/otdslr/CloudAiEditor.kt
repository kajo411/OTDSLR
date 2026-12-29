package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.roundToInt

/** Cloud image editor. Credentials are injected at build time, never hard-coded. */
object CloudAiEditor {
    private const val MAX_REQUEST_IMAGE_BYTES = 3_300_000

    fun edit(source: Bitmap, prompt: String): Bitmap {
        val endpoint = BuildConfig.API_BASE_URL.trim()
        val accessToken = BuildConfig.API_ACCESS_TOKEN.trim()
        check(endpoint.startsWith("https://")) { "Cloud AI endpoint is not configured yet" }
        check(accessToken.isNotBlank()) { "Cloud AI access is not configured yet" }

        val imageBytes = encodeForUpload(source)
        val body = JSONObject()
            .put("imageBase64", Base64.encodeToString(imageBytes, Base64.NO_WRAP))
            .put("mimeType", "image/jpeg")
            .put("prompt", prompt)
            .put("aspectRatio", nearestAspectRatio(source.width.toFloat() / source.height))
            .toString().toByteArray(Charsets.UTF_8)

        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $accessToken")
            setFixedLengthStreamingMode(body.size)
        }
        try {
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching { JSONObject(responseText).optString("error") }.getOrNull()
                throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "Cloud AI request failed ($status)")
            }
            val response = JSONObject(responseText)
            val bytes = Base64.decode(response.getString("imageBase64"), Base64.DEFAULT)
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IllegalStateException("Cloud AI returned an unreadable image")
        } finally {
            connection.disconnect()
        }
    }

    private fun encodeForUpload(source: Bitmap): ByteArray {
        var working = source
        var owned = false
        try {
            val longest = maxOf(source.width, source.height)
            if (longest > 2560) {
                val scale = 2560f / longest
                working = Bitmap.createScaledBitmap(source,
                    (source.width * scale).roundToInt().coerceAtLeast(1),
                    (source.height * scale).roundToInt().coerceAtLeast(1), true)
                owned = working !== source
            }
            var quality = 92
            while (true) {
                val output = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, quality, output)
                val bytes = output.toByteArray()
                if (bytes.size <= MAX_REQUEST_IMAGE_BYTES) return bytes
                if (quality > 72) { quality -= 5; continue }
                if (maxOf(working.width, working.height) <= 1600) {
                    throw IllegalStateException("Photo is too large to upload. Choose a smaller image.")
                }
                val scale = 0.82f
                val smaller = Bitmap.createScaledBitmap(working,
                    (working.width * scale).roundToInt().coerceAtLeast(1),
                    (working.height * scale).roundToInt().coerceAtLeast(1), true)
                if (owned) working.recycle()
                working = smaller
                owned = true
                quality = 88
            }
        } finally {
            if (owned && !working.isRecycled) working.recycle()
        }
    }

    private fun nearestAspectRatio(value: Float): String {
        val ratios = listOf("1:1" to 1f, "4:3" to 4f/3f, "3:2" to 1.5f,
            "16:9" to 16f/9f, "21:9" to 21f/9f, "3:4" to 3f/4f,
            "2:3" to 2f/3f, "9:16" to 9f/16f, "4:5" to 4f/5f, "5:4" to 5f/4f)
        return ratios.minBy { abs(it.second - value) }.first
    }
}