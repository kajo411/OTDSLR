package com.kajo.otdslr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(9, 9, 9)
        window.navigationBarColor = android.graphics.Color.rgb(9, 9, 9)
        setContent { OtdslrEditor(::decodePhoto, ::savePhoto) }
    }

    private suspend fun decodePhoto(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val resolver = contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            var sample = 1
            while (bounds.outWidth / sample > 4096 || bounds.outHeight / sample > 4096) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } catch (_: Exception) { null }
    }
    private suspend fun savePhoto(bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "OTDSLR_" + System.currentTimeMillis() + ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/OTDSLR")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
        try {
            val written = contentResolver.openOutputStream(uri)?.use { stream -> bitmap.compress(Bitmap.CompressFormat.JPEG, 96, stream) } ?: false
            if (!written) { contentResolver.delete(uri, null, null); return@withContext false }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                contentResolver.update(uri, ready, null, null)
            }
            true
        } catch (_: Exception) {
            contentResolver.delete(uri, null, null)
            false
        }
    }
}

@Composable
private fun OtdslrEditor(loadPhoto: suspend (Uri) -> Bitmap?, savePhoto: suspend (Bitmap) -> Boolean) {
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var enhanced by remember { mutableStateOf<Bitmap?>(null) }
    var selectedLook by remember { mutableStateOf("DSLR AUTO") }
    var isProcessing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Choose a photo to get started") }
    val scope = rememberCoroutineScope()
    val looks = listOf("DSLR AUTO", "SONY", "CANON", "LEICA", "FUJIFILM")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            isProcessing = true
            status = "Loading photo…"
            val bitmap = loadPhoto(uri)
            original = bitmap
            enhanced = null
            status = if (bitmap == null) "Couldn't open this photo" else "Photo ready"
            isProcessing = false
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFFE5BD78), background = Color(0xFF090909),
        surface = Color(0xFF191919), onSurface = Color(0xFFF4F1EA)
    )) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF090909))
                .verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("OTDSLR", style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Black, color = Color.White)
                    Text("ONE TAP. CAMERA-STYLE RESULTS.", style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFB7A17B))
                }
                Text("BETA", color = Color(0xFFE5BD78), style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().height(390.dp)
                    .background(Color(0xFF191919), RoundedCornerShape(22.dp)),
                contentAlignment = Alignment.Center
            ) {
                val shown = enhanced ?: original
                if (shown != null) Image(
                    shown.asImageBitmap(), contentDescription = "Photo preview",
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit
                ) else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("DSLR", color = Color(0xFFE5BD78), style = MaterialTheme.typography.displayLarge)
                    Text("Your photo appears here", color = Color.LightGray)
                }
                if (isProcessing) CircularProgressIndicator(color = Color(0xFFE5BD78))
            }
            Spacer(Modifier.height(10.dp))
            Text(status, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(18.dp))
            Text("CAMERA LOOK", Modifier.fillMaxWidth(), color = Color(0xFFE5BD78),
                style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                looks.forEach { look ->
                    FilterChip(
                        selected = selectedLook == look, onClick = { selectedLook = look },
                        label = { Text(look, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFE5BD78),
                            selectedLabelColor = Color.Black
                        )
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { picker.launch("image/*") },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292929)),
                shape = RoundedCornerShape(14.dp)
            ) { Text(if (original == null) "CHOOSE PHOTO" else "CHANGE PHOTO", color = Color.White) }
            Spacer(Modifier.height(9.dp))
            Button(
                onClick = {
                    val source = original ?: return@Button
                    scope.launch {
                        isProcessing = true
                        status = "Enhancing on device…"
                        val processed = withContext(Dispatchers.Default) {
                            ImageEnhancer.enhance(source, selectedLook)
                        }
                        enhanced = processed
                        status = "Enhancement complete"
                        isProcessing = false
                    }
                },
                enabled = original != null && !isProcessing,
                modifier = Modifier.fillMaxWidth().height(58.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE5BD78)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(if (isProcessing) "PROCESSING…" else "✦  DSLR AUTO",
                    color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
            if (enhanced != null) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    val result = enhanced ?: return@Button
                    scope.launch {
                        isProcessing = true
                        status = "Saving to gallery…"
                        val saved = savePhoto(result)
                        status = if (saved) "Saved to Pictures/OTDSLR" else "Couldn't save photo"
                        isProcessing = false
                    }
                }, enabled = !isProcessing, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF343434)),
                    shape = RoundedCornerShape(14.dp)) { Text("SAVE TO GALLERY", color = Color.White) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { enhanced = null; status = "Original photo" }) { Text("SHOW ORIGINAL") }
            }
            Spacer(Modifier.height(16.dp))
            Text("On-device processing · Photos stay on your device",
                color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
    }
}
