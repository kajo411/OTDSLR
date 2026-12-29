package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                OtdslrEditor()
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun OtdslrEditor() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var enhanced by remember { mutableStateOf<Bitmap?>(null) }
    var isProcessing by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it)
                    }
                }
                original = bitmap
                enhanced = null
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF090A0C)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("OTDSLR", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("ONE-TAP PHOTO LAB", color = Color(0xFF9DA3AD), fontSize = 10.sp, letterSpacing = 2.sp)
                }
                Text("AUTO", color = Color(0xFFD6B77A), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }

            Spacer(Modifier.height(24.dp))

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .background(Color(0xFF17191E), RoundedCornerShape(22.dp)),
                contentAlignment = Alignment.Center
            ) {
                val shown = enhanced ?: original
                if (shown != null) {
                    Image(
                        bitmap = shown.asImageBitmap(),
                        contentDescription = "Selected photo preview",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("DSLR", color = Color(0xFFD6B77A), fontSize = 42.sp, fontWeight = FontWeight.Light)
                        Spacer(Modifier.height(8.dp))
                        Text("Your photo, reimagined.", color = Color.White, fontSize = 16.sp)
                        Text("Choose a photo to get started", color = Color(0xFF9DA3AD), fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            Button(
                onClick = { picker.launch("image/*") },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242830))
            ) {
                Text(if (original == null) "CHOOSE PHOTO" else "CHANGE PHOTO", color = Color.White)
            }

            Spacer(Modifier.height(10.dp))

            Button(
                onClick = {
                    val source = original ?: return@Button
                    scope.launch {
                        isProcessing = true
                        enhanced = withContext(Dispatchers.Default) { applyAutoLook(source) }
                        isProcessing = false
                    }
                },
                enabled = original != null && !isProcessing,
                modifier = Modifier.fillMaxWidth().height(58.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFD6B77A),
                    disabledContainerColor = Color(0xFF514A3D)
                )
            ) {
                Text(
                    if (isProcessing) "PROCESSING..." else "✦  DSLR AUTO",
                    color = Color(0xFF17130B),
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "Sony  •  Canon  •  Leica  •  Fujifilm",
                color = Color(0xFF858B96),
                fontSize = 11.sp
            )
        }
    }
}

/**
 * Initial on-device tonal pass. This is a lightweight starting point,
 * not an AI model and not a substitute for real depth-aware bokeh.
 */
private fun applyAutoLook(input: Bitmap): Bitmap {
    val output = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
    val contrast = 1.06f
    val brightness = 2f
    val translate = (1f - contrast) * 128f + brightness
    val matrix = ColorMatrix(
        floatArrayOf(
            contrast, 0f, 0f, 0f, translate + 1f,
            0f, contrast, 0f, 0f, translate,
            0f, 0f, contrast, 0f, translate - 1f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    matrix.postConcat(ColorMatrix().apply { setSaturation(1.04f) })
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(matrix)
    }
    Canvas(output).drawBitmap(input, 0f, 0f, paint)
    return output
}
