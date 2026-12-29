package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Master and per-channel five-point RGB tone curves. */
object ColorCurve {
    private val identity = floatArrayOf(0f, 25f, 50f, 75f, 100f)

    private fun readCurve(json: JSONObject, key: String): IntArray {
        val array = json.optJSONArray(key) ?: JSONArray()
        val points = FloatArray(5) { i ->
            if (array.length() > i) array.optDouble(i, identity[i].toDouble()).toFloat().coerceIn(0f, 100f)
            else identity[i]
        }
        return IntArray(256) { input ->
            val x = input / 255f * 4f
            val left = x.toInt().coerceIn(0, 3)
            val output = points[left] + (points[left + 1] - points[left]) * (x - left)
            (output * 2.55f).roundToInt().coerceIn(0, 255)
        }
    }

    fun apply(source: Bitmap, curveJson: String): Bitmap {
        val json = JSONObject(curveJson)
        val master = readCurve(json, "rgb")
        val red = readCurve(json, "r")
        val green = readCurve(json, "g")
        val blue = readCurve(json, "b")
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(source.width)
        for (y in 0 until source.height) {
            source.getPixels(row, 0, source.width, 0, y, source.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                row[x] = Color.argb(Color.alpha(pixel),
                    red[master[Color.red(pixel)]],
                    green[master[Color.green(pixel)]],
                    blue[master[Color.blue(pixel)]])
            }
            output.setPixels(row, 0, source.width, 0, y, source.width, 1)
        }
        return output
    }
}
