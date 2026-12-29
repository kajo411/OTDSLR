package com.kajo.otdslr

import android.app.Activity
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
import androidx.core.view.WindowCompat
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(11, 12, 14)
        window.navigationBarColor = android.graphics.Color.rgb(11, 12, 14)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent { OtdslrEditor(::decodePhoto, ::savePhoto) }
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
    savePhoto: suspend (Bitmap) -> Boolean
) {
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var enhanced by remember { mutableStateOf<Bitmap?>(null) }
    var analysis by remember { mutableStateOf<SceneDecision?>(null) }
    var showOriginal by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Choose a photo to begin") }
    var deviceScan by remember { mutableStateOf<DeviceScanResult?>(null) }
    var isScanningDevice by remember { mutableStateOf(false) }
    var chatGptConnected by remember { mutableStateOf(ChatGPTPlanClient.isConnected(androidx.compose.ui.platform.LocalContext.current)) }
    var chatGptAccount by remember { mutableStateOf(ChatGPTPlanClient.accountLabel(androidx.compose.ui.platform.LocalContext.current)) }
    var isConnectingChatGpt by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    // Automatically inspect on-device AI and camera capabilities whenever the editor opens.
    LaunchedEffect(Unit) {
        chatGptConnected = ChatGPTPlanClient.isConnected(context)
        chatGptAccount = ChatGPTPlanClient.accountLabel(context)
        isScanningDevice = true
        deviceScan = runCatching {
            withContext(Dispatchers.IO) { DeviceAiScanner.scan(context) }
        }.getOrNull()
        isScanningDevice = false
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !isProcessing) scope.launch {
            isProcessing = true
            status = "Loading your photo…"
            try {
                val bitmap = loadPhoto(uri)
                original = bitmap
                enhanced = null
                analysis = null
                showOriginal = false
                if (bitmap == null) {
                    status = "Couldn't open this photo. Try another file."
                } else {
                    status = if (ChatGPTPlanClient.isConnected(context)) {
                        "ChatGPT is analyzing your photo and designing its camera treatment…"
                    } else {
                        "Local AI is analyzing your photo. Connect ChatGPT for Maximum AI Mode."
                    }
                    val decision = if (ChatGPTPlanClient.isConnected(context)) {
                        val ai = ChatGPTPlanClient.analyzePhoto(
                            context, bitmap, AiPromptBuilder.build("AUTO")
                        )
                        SceneDecision(ai.scene, ai.look, ai.reason, true, ai.prompt, "CHATGPT")
                    } else {
                        PhotoSceneAnalyzer.analyze(bitmap)
                    }
                    analysis = decision
                    status = "Applying ${decision.look} to your ${decision.scene.lowercase()}…"
                    val editResult = withContext(Dispatchers.Default) {
                        LocalPhotoEditor.edit(bitmap, decision.look)
                    }
                    enhanced = editResult.bitmap
                    showOriginal = false
                    val engine = decision.engine
                    status = if (editResult.personBokehApplied) {
                        "$engine chose ${decision.look} • person separation applied"
                    } else {
                        "$engine chose ${decision.look} • background blur skipped when depth/person mask was uncertain"
                    }
                }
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
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 18.dp, bottom = 18.dp),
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

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Panel
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("MAXIMUM AI MODE", color = Gold, fontWeight = FontWeight.Bold)
                            Text(
                                if (chatGptConnected) chatGptAccount else "Connect ChatGPT for image-aware camera matching and custom edit prompts",
                                color = Muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text(
                            if (chatGptConnected) "CONNECTED" else "OPTIONAL",
                            color = if (chatGptConnected) Gold else Muted,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (chatGptConnected) {
                        OutlinedButton(
                            onClick = {
                                ChatGPTPlanClient.disconnect(context)
                                chatGptConnected = false
                                chatGptAccount = "Not connected"
                                status = "ChatGPT disconnected. Local AI mode remains available."
                            },
                            enabled = !isProcessing && !isConnectingChatGpt,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("DISCONNECT CHATGPT") }
                    } else {
                        Button(
                            onClick = {
                                val activity = context as? Activity
                                if (activity == null) {
                                    status = "Could not open secure ChatGPT sign-in."
                                } else scope.launch {
                                    isConnectingChatGpt = true
                                    status = "Opening secure ChatGPT sign-in…"
                                    try {
                                        chatGptAccount = ChatGPTPlanClient.signIn(activity)
                                        chatGptConnected = true
                                        status = "ChatGPT connected. Choose a photo for Maximum AI Mode."
                                    } catch (error: Exception) {
                                        status = error.message ?: "ChatGPT sign-in failed. Please try again."
                                    } finally {
                                        isConnectingChatGpt = false
                                    }
                                }
                            },
                            enabled = !isProcessing && !isConnectingChatGpt,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                        ) {
                            if (isConnectingChatGpt) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("CONTINUE WITH CHATGPT", fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        "Maximum AI uses your authorized ChatGPT plan for photo analysis and prompt creation. Image editing remains on-device in this build.",
                        color = Muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            Spacer(Modifier.height(18.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Panel
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("DEVICE AI CHECK", color = Gold, fontWeight = FontWeight.Bold)
                            Text(
                                if (isScanningDevice) "Checking local AI and camera capabilities…"
                                else deviceScan?.deviceName ?: "Device scan could not complete",
                                color = Muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (isScanningDevice) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Gold, strokeWidth = 2.dp)
                        } else {
                            Text(if (deviceScan != null) "SCANNED" else "SCAN FAILED", color = Gold, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                    deviceScan?.let { scan ->
                        Text("${scan.androidVersion} · ${scan.chipset} · ${scan.ramGb} GB RAM", color = Muted, style = MaterialTheme.typography.bodySmall)
                        scan.capabilities.forEach { capability ->
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Text(capability.title, modifier = Modifier.weight(1f), color = Color(0xFFE2E0DC), style = MaterialTheme.typography.bodySmall)
                                    Text(capability.status, color = Gold, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
                                }
                                Text(
                                    capability.detail,
                                    color = Muted,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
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
                                if (showOriginal) "ORIGINAL" else "AUTO • ${analysis?.look ?: "AUTO"}",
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
            SectionHeading("AUTOMATIC AI DIRECTION", "OTDSLR analyzes every photo and chooses the look")
            Spacer(Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Panel
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("AI CAMERA MATCH", color = Gold, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(
                            analysis?.engine ?: "AUTO",
                            color = Muted,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Text(
                        analysis?.let { "${it.scene}  ·  ${it.look}" } ?: "Waiting for a photo",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        analysis?.reason ?: "Choose a photo. OTDSLR will inspect its subject, lighting, composition, and colors, then select the most suitable camera character automatically.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!analysis?.prompt.isNullOrBlank()) {
                        HorizontalDivider(color = PanelRaised)
                        Text("AI EDIT PROMPT", color = Gold, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text(analysis?.prompt.orEmpty(), color = Muted, style = MaterialTheme.typography.bodySmall)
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
                if (chatGptConnected) "CHATGPT PLAN ANALYSIS  •  LOCAL PHOTO EDITING  •  ORIGINAL KEPT"
                else "LOCAL AI MODE  •  NO CHATGPT LOGIN  •  ORIGINAL KEPT",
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
