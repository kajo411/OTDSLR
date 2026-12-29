package com.kajo.otdslr

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF0B0C0E)
private val Panel = Color(0xFF17191D)
private val PanelRaised = Color(0xFF202329)
private val Gold = Color(0xFFE8C58D)
private val Muted = Color(0xFF9B9DA3)
private val Looks = listOf("AUTO", "SONY", "CANON", "LEICA", "FUJIFILM")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(11, 12, 14)
        window.navigationBarColor = android.graphics.Color.rgb(11, 12, 14)
        window.decorView.systemUiVisibility = 0
        setContent { OtdslrEditor(::decodePhoto, ::savePhoto, CloudAiEditor::edit) }
    }

    private suspend fun decodePhoto(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val resolver = contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            var sample = 1
            while (bounds.outWidth / sample > 4096 ||
                bounds.outHeight / sample > 4096 ||
                (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 16_000_000L
            ) sample *= 2

            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return@withContext null

            val orientation = resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            }
            if (matrix.isIdentity) decoded else {
                val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (oriented !== decoded) decoded.recycle()
                oriented
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun savePhoto(bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "OTDSLR_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/OTDSLR")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext false
        try {
            val written = contentResolver.openOutputStream(uri)?.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 96, stream)
            } ?: false
            if (!written) {
                contentResolver.delete(uri, null, null)
                return@withContext false
            }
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
private fun OtdslrEditor(
    loadPhoto: suspend (Uri) -> Bitmap?,
    savePhoto: suspend (Bitmap) -> Boolean,
    editPhoto: suspend (Bitmap, String) -> Bitmap
) {
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var enhanced by remember { mutableStateOf<Bitmap?>(null) }
    var selectedLook by remember { mutableStateOf("AUTO") }
    var portraitBokeh by remember { mutableStateOf(false) }
    var bokehStrength by remember { mutableFloatStateOf(0.55f) }
    var showOriginal by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Choose a photo to begin") }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !isProcessing) scope.launch {
            isProcessing = true
            status = "Loading your photo…"
            try {
                val bitmap = loadPhoto(uri)
                original = bitmap
                enhanced = null
                showOriginal = false
                status = if (bitmap == null) "Couldn't open this photo. Try another file." else "Ready for enhancement"
            } catch (_: Exception) {
                status = "Couldn't open this photo. Try another file."
            } finally {
                isProcessing = false
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Gold,
            onPrimary = Ink,
            background = Ink,
            surface = Panel,
            onSurface = Color(0xFFF4F1EA),
            secondary = Gold
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .background(Ink)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "OTDSLR",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                    Text(
                        "ONE TAP PHOTO STUDIO",
                        style = MaterialTheme.typography.labelSmall,
                        color = Gold,
                        letterSpacing = 1.6.sp
                    )
                }
                Surface(shape = CircleShape, color = PanelRaised) {
                    Text(
                        "BETA",
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                        color = Gold,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            Box(
                modifier = Modifier.fillMaxWidth()
                    .aspectRatio(0.92f)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Panel),
                contentAlignment = Alignment.Center
            ) {
                val preview = if (showOriginal) original else (enhanced ?: original)
                if (preview != null) {
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = if (showOriginal) "Original photo" else "Edited photo preview",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                    if (enhanced != null) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                            color = Color.Black.copy(alpha = 0.68f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                if (showOriginal) "ORIGINAL" else selectedLook,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("OT", color = Gold, style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Light)
                        Text("YOUR PHOTO, REIMAGINED", color = Muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (isProcessing) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Gold, strokeWidth = 3.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(status, color = Color.White, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(status, color = Muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)

            Spacer(Modifier.height(24.dp))
            SectionHeading("CAMERA LOOK", "Choose your color character")
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Looks.forEach { look ->
                    val selected = selectedLook == look
                    Surface(
                        onClick = { selectedLook = look },
                        enabled = !isProcessing,
                        shape = RoundedCornerShape(13.dp),
                        color = if (selected) Gold else Panel,
                        border = if (selected) null else androidx.compose.foundation.BorderStroke(1.dp, PanelRaised)
                    ) {
                        Text(
                            look,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 12.dp),
                            color = if (selected) Ink else Color(0xFFE2E0DC),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            AiPromptCard(look = selectedLook, onCopy = { clipboard.setText(AnnotatedString(it)) })

            Spacer(Modifier.height(18.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Panel,
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("PORTRAIT BOKEH", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Person-aware background softening",
                                color = Muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = portraitBokeh,
                            onCheckedChange = { portraitBokeh = it },
                            enabled = !isProcessing
                        )
                    }
                    if (portraitBokeh) {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("BLUR STRENGTH", color = Muted, style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${(bokehStrength * 100).toInt()}%",
                                color = Gold,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        Slider(
                            value = bokehStrength,
                            onValueChange = { bokehStrength = it },
                            valueRange = 0.2f..0.9f,
                            enabled = !isProcessing
                        )
                        Text(
                            "Best with a clearly visible person. Other subjects may not be detected.",
                            color = Muted,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))
            Button(
                onClick = { picker.launch("image/*") },
                enabled = !isProcessing,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PanelRaised, contentColor = Color.White)
            ) {
                Text(if (original == null) "CHOOSE A PHOTO" else "CHANGE PHOTO", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    val source = original ?: return@Button
                    scope.launch {
                        isProcessing = true
                        status = "Sending photo to cloud AI…"
                        try {
                            val prompt = buildString {
                                append(AiPromptBuilder.build(selectedLook))
                                if (portraitBokeh) {
                                    append("\n\nApply natural depth-aware background blur at " + (bokehStrength * 100).toInt() + "% strength. Keep the subject sharp and unchanged.")
                                }
                            }
                            val result = withContext(Dispatchers.IO) { editPhoto(source, prompt) }
                            enhanced = result
                            showOriginal = false
                            status = "Cloud AI edit complete • $selectedLook look"
                        } catch (error: IllegalStateException) {
                            status = error.message ?: "Cloud AI is not configured yet"
                        } catch (_: OutOfMemoryError) {
                            status = "Photo is too large to process"
                        } catch (_: Exception) {
                            status = "Cloud AI edit failed. Check connection and try again."
                        } finally {
                            isProcessing = false
                        }
                    }
                },
                enabled = original != null && !isProcessing,
                modifier = Modifier.fillMaxWidth().height(58.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Gold,
                    contentColor = Ink,
                    disabledContainerColor = PanelRaised,
                    disabledContentColor = Muted
                )
            ) {
                Text(
                    if (isProcessing) "PROCESSING…" else "✦  DSLR AUTO",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (enhanced != null) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { showOriginal = !showOriginal },
                        enabled = !isProcessing,
                        modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, PanelRaised)
                    ) {
                        Text(if (showOriginal) "SHOW RESULT" else "COMPARE", color = Color.White)
                    }
                    Button(
                        onClick = {
                            val result = enhanced ?: return@Button
                            scope.launch {
                                isProcessing = true
                                status = "Saving to gallery…"
                                try {
                                    val saved = savePhoto(result)
                                    status = if (saved) "Saved to Pictures/OTDSLR" else "Couldn't save photo"
                                } catch (_: Exception) {
                                    status = "Couldn't save photo"
                                } finally {
                                    isProcessing = false
                                }
                            }
                        },
                        enabled = !isProcessing,
                        modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PanelRaised, contentColor = Gold)
                    ) {
                        Text("SAVE PHOTO", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = PanelRaised)
            Spacer(Modifier.height(14.dp))
            Text(
                "CLOUD AI PROCESSING  •  ORIGINAL PHOTO KEPT IN APP",
                color = Muted,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, color = Gold, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(3.dp))
        Text(subtitle, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
