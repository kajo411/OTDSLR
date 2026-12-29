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
    val context = androidx.compose.ui.platform.LocalContext.current
    var chatGptConnected by remember { mutableStateOf(ChatGPTPlanClient.isConnected(context)) }
    var chatGptAccount by remember { mutableStateOf(ChatGPTPlanClient.accountLabel(context)) }
    var isConnectingChatGpt by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        chatGptConnected = ChatGPTPlanClient.isConnected(context)
        chatGptAccount = ChatGPTPlanClient.accountLabel(context)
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
                        LocalPhotoEditor.edit(bitmap, decision.look, decision.prompt)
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
            } catch (error: Exception) {
                status = error.message ?: "Photo processing failed. Please try again."
            } finally {
                isProcessing = false
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(primary = Gold, onPrimary = Ink, background = Ink,
            surface = Panel, onSurface = Color(0xFFF4F1EA), secondary = Gold)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().background(Ink).statusBarsPadding()
                .navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (selectedTab == 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("OTDSLR", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Black, color = Color.White)
                    Text("ONE-TAP PHOTO", style = MaterialTheme.typography.labelSmall,
                        color = Muted, letterSpacing = 1.2.sp)
                }
                Surface(shape = CircleShape, color = PanelRaised) {
                    Text(if (chatGptConnected) "AI CONNECTED" else "AUTO MODE",
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        color = Gold, style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold)
                }
            }


            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().aspectRatio(0.88f)
                .clip(RoundedCornerShape(22.dp)).background(Panel),
                contentAlignment = Alignment.Center) {
                val preview = if (showOriginal) original else (enhanced ?: original)
                if (preview != null) {
                    Image(bitmap = preview.asImageBitmap(),
                        contentDescription = if (showOriginal) "Original photo" else "Edited photo preview",
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    if (enhanced != null) {
                        Surface(Modifier.align(Alignment.TopStart).padding(10.dp),
                            color = Color.Black.copy(alpha = 0.68f),
                            shape = RoundedCornerShape(8.dp)) {
                            Text(if (showOriginal) "ORIGINAL" else "AUTO • ${analysis?.look ?: "DSLR"}",
                                Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                color = Color.White, style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("OT", color = Gold, style = MaterialTheme.typography.displayLarge,
                            fontWeight = FontWeight.Light)
                        Text("SELECT A PHOTO TO START", color = Muted,
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (isProcessing) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Gold, strokeWidth = 3.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(status, color = Color.White,
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(status, color = Muted, style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center, maxLines = 2)

            Spacer(Modifier.height(14.dp))
            Button(onClick = {
                if (original == null) picker.launch("image/*") else {
                    showOriginal = false
                    scope.launch {
                        isProcessing = true
                        status = "Analyzing and processing your photo…"
                        try {
                            val source = original ?: return@launch
                            val decision = if (ChatGPTPlanClient.isConnected(context)) {
                                val ai = ChatGPTPlanClient.analyzePhoto(
                                    context, source, AiPromptBuilder.build("AUTO"))
                                SceneDecision(ai.scene, ai.look, ai.reason, true, ai.prompt, "CHATGPT")
                            } else PhotoSceneAnalyzer.analyze(source)
                            analysis = decision
                            enhanced = withContext(Dispatchers.Default) {
                                LocalPhotoEditor.edit(source, decision.look, decision.prompt).bitmap
                            }
                            status = "Done · ${decision.look} look selected automatically"
                        } catch (error: Exception) {
                            status = error.message ?: "Photo processing failed. Please try again."
                        } finally { isProcessing = false }
                    }
                }
            }, enabled = !isProcessing, modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)) {
                Text(when {
                    isProcessing -> "PROCESSING…"
                    original == null -> "CHOOSE PHOTO"
                    enhanced == null -> "PROCESS PHOTO"
                    else -> "PROCESS AGAIN"
                }, fontWeight = FontWeight.Bold)
            }

            if (enhanced != null) {
                Spacer(Modifier.height(9.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedButton(onClick = { showOriginal = !showOriginal },
                        enabled = !isProcessing, modifier = Modifier.weight(1f).height(48.dp)) {
                        Text(if (showOriginal) "SHOW RESULT" else "COMPARE")
                    }
                    Button(onClick = {
                        val result = enhanced ?: return@Button
                        scope.launch {
                            isProcessing = true
                            status = "Saving photo…"
                            try {
                                status = if (savePhoto(result)) "Saved to Pictures/OTDSLR"
                                    else "Couldn't save photo"
                            } catch (_: Exception) { status = "Couldn't save photo" }
                            finally { isProcessing = false }
                        }
                    }, enabled = !isProcessing, modifier = Modifier.weight(1f).height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PanelRaised,
                            contentColor = Gold)) { Text("SAVE PHOTO") }
                }
                TextButton(onClick = { picker.launch("image/*") }, enabled = !isProcessing) {
                    Text("CHANGE PHOTO", color = Muted)
                }
            } else if (original != null) {
                TextButton(onClick = { picker.launch("image/*") }, enabled = !isProcessing) {
                    Text("Choose a different photo", color = Muted)
                }
            }

            if (analysis != null) {
                Spacer(Modifier.height(10.dp))
                Text("${analysis?.scene ?: "AUTO"}  ·  ${analysis?.look ?: "AUTO"}",
                    color = Gold, style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold)
                Text(analysis?.reason.orEmpty(), color = Muted,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(8.dp))
            Text("Original photo stays untouched", color = Muted,
                style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            } else {
                Spacer(Modifier.height(18.dp))
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = Panel) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("CHATGPT AI", color = Color.White,
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text("Connect your account to let ChatGPT analyze each photo and choose its camera look automatically.",
                            color = Muted, style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center)
                        Spacer(Modifier.height(20.dp))
                        Surface(shape = CircleShape,
                            color = if (chatGptConnected) Color(0xFF173A2A) else PanelRaised) {
                            Text(if (chatGptConnected) "CONNECTED" else "NOT CONNECTED",
                                Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                color = if (chatGptConnected) Color(0xFF8BE0A9) else Gold,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold)
                        }
                        if (chatGptConnected) {
                            Spacer(Modifier.height(10.dp))
                            Text(chatGptAccount, color = Color.White,
                                style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(18.dp))
                            OutlinedButton(onClick = {
                                ChatGPTPlanClient.disconnect(context)
                                chatGptConnected = false
                                chatGptAccount = "Not connected"
                                status = "ChatGPT disconnected"
                            }, enabled = !isProcessing && !isConnectingChatGpt,
                                modifier = Modifier.fillMaxWidth().height(50.dp)) {
                                Text("DISCONNECT ACCOUNT")
                            }
                        } else {
                            Spacer(Modifier.height(18.dp))
                            Button(onClick = {
                                val activity = context as? Activity
                                if (activity == null) status = "Couldn't open secure sign-in"
                                else scope.launch {
                                    isConnectingChatGpt = true
                                    status = "Waiting for secure ChatGPT sign-in…"
                                    try {
                                        chatGptAccount = ChatGPTPlanClient.signIn(activity)
                                        chatGptConnected = true
                                        val pendingPhoto = original
                                        if (pendingPhoto != null) {
                                            selectedTab = 0
                                            isProcessing = true
                                            showOriginal = false
                                            status = "ChatGPT connected · analyzing your photo…"
                                            try {
                                                val ai = ChatGPTPlanClient.analyzePhoto(
                                                    context, pendingPhoto, AiPromptBuilder.build("AUTO"))
                                                val decision = SceneDecision(
                                                    ai.scene, ai.look, ai.reason, true, ai.prompt, "CHATGPT"
                                                )
                                                analysis = decision
                                                status = "Applying ${decision.look} to your ${decision.scene.lowercase()}…"
                                                enhanced = withContext(Dispatchers.Default) {
                                                    LocalPhotoEditor.edit(
                                                        pendingPhoto, decision.look, decision.prompt
                                                    ).bitmap
                                                }
                                                status = "Done · ChatGPT chose ${decision.look}"
                                            } catch (processingError: Exception) {
                                                status = processingError.message
                                                    ?: "ChatGPT connected, but photo processing failed. Tap Process to retry."
                                            } finally {
                                                isProcessing = false
                                            }
                                        } else {
                                            selectedTab = 0
                                            status = "ChatGPT connected · choose a photo and processing will start automatically."
                                        }
                                    } catch (error: Exception) {
                                        status = error.message ?: "ChatGPT sign-in failed"
                                    } finally { isConnectingChatGpt = false }
                                }
                            }, enabled = !isConnectingChatGpt,
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Gold,
                                    contentColor = Ink)) {
                                if (isConnectingChatGpt) {
                                    CircularProgressIndicator(Modifier.size(19.dp),
                                        color = Ink, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(9.dp))
                                    Text("CONNECTING…")
                                } else Text("CONTINUE WITH CHATGPT",
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(if (chatGptConnected)
                    "ChatGPT will be used automatically when you process a photo."
                    else "You can still use OTDSLR in local mode without connecting.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center)
            }
        }
        NavigationBar(containerColor = Panel, contentColor = Muted) {
            NavigationBarItem(selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                icon = { Text("✦", color = if (selectedTab == 0) Gold else Muted) },
                label = { Text("STUDIO") }, colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Gold, selectedTextColor = Gold,
                    indicatorColor = PanelRaised, unselectedTextColor = Muted))
            NavigationBarItem(selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                icon = { Text("AI", color = if (selectedTab == 1) Gold else Muted,
                    fontWeight = FontWeight.Bold) },
                label = { Text("AI ACCOUNT") }, colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Gold, selectedTextColor = Gold,
                    indicatorColor = PanelRaised, unselectedTextColor = Muted))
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
