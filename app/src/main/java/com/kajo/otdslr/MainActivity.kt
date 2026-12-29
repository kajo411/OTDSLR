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
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF0B0C0E)
private val Panel = Color(0xFF17191D)
private val PanelRaised = Color(0xFF202329)
private val GlassTint = Color(0xFFB8C7D9)
private val Gold = Color(0xFFE8C58D)
private val Muted = Color(0xFF9B9DA3)

private fun portraitBlurStrength(preset: String): Float = when (preset) {
    "Soft Blur" -> 0.24f
    "Hasselblad Blur" -> 0.62f
    else -> 0.40f
}


class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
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
            // Keep more of the source photo's real detail while bounding memory use.
            // A 24 MP ceiling avoids the aggressive downsampling that softened
            // higher-resolution phone photos in the previous 16 MP / 4096 px path.
            while (bounds.outWidth / sample > 6144 ||
                bounds.outHeight / sample > 6144 ||
                (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 24_000_000L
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
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, stream)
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

private fun Modifier.liquidTouch(): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val animationScope = rememberCoroutineScope()
    val press = remember { Animatable(0f) }
    var touchPoint by remember { mutableStateOf(Offset.Zero) }

    this
        .graphicsLayer {
            val scale = 1f - (press.value * 0.014f)
            scaleX = scale
            scaleY = scale
        }
        .drawWithContent {
            drawContent()
            if (press.value > 0.001f) {
                // A touch-origin highlight makes the haptic and glass response
                // feel like one event instead of two unrelated effects.
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.30f * press.value),
                            Color(0xFFB9D8F5).copy(alpha = 0.12f * press.value),
                            Color.Transparent
                        ),
                        center = touchPoint,
                        radius = size.maxDimension * 1.15f
                    )
                )
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.18f * press.value),
                            Color.Transparent,
                            Color.White.copy(alpha = 0.07f * press.value)
                        )
                    )
                )
            }
        }
        .pointerInput(haptic) {
            detectTapGestures(
                onPress = { offset ->
                    touchPoint = offset
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    animationScope.launch {
                        press.animateTo(1f, tween(durationMillis = 105))
                    }
                    tryAwaitRelease()
                    animationScope.launch {
                        press.animateTo(0f, tween(durationMillis = 280))
                    }
                }
            )
        }
}
@Composable
private fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.17f),
                        Color(0xFF9EADC0).copy(alpha = 0.075f),
                        Color.White.copy(alpha = 0.035f)
                    )
                )
            )
            .border(
                BorderStroke(
                    1.dp,
                    Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.52f),
                            Color.White.copy(alpha = 0.12f),
                            GlassTint.copy(alpha = 0.24f)
                        )
                    )
                ),
                shape
            ),
        content = {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.10f), Color.Transparent)
                            )
                        )
                )
                Box(
                    Modifier
                        .fillMaxWidth(0.72f)
                        .height(1.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, Color.White.copy(alpha = 0.58f), Color.Transparent)
                            )
                        )
                )
                content()
            }
        }
    )
}
@Composable
private fun OtdslrEditor(
    loadPhoto: suspend (Uri) -> Bitmap?,
    savePhoto: suspend (Bitmap) -> Boolean
) {
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var enhanced by remember { mutableStateOf<Bitmap?>(null) }
    var colorEnhanced by remember { mutableStateOf<Bitmap?>(null) }
    var analysis by remember { mutableStateOf<SceneDecision?>(null) }
    var sliderPosition by remember { mutableFloatStateOf(0.5f) }
    var showPreview by remember { mutableStateOf(false) }
    var previewMode by remember { mutableStateOf("After") }
    var isProcessing by remember { mutableStateOf(false) }
    var hasMainApplied by remember { mutableStateOf(false) }
    var hasBwApplied by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Choose A Photo To Begin") }
    var progress by remember { mutableFloatStateOf(0f) }
    var processingDetail by remember { mutableStateOf("") }
    var appliedProfile by remember { mutableStateOf("Leica Auto") }
    var portraitMode by remember { mutableStateOf(false) }
    var digicamMode by remember { mutableStateOf(false) }
    var digicamStyle by remember { mutableStateOf("CCD") }
    var portraitPreset by remember { mutableStateOf("Natural") }
    var portraitPreview by remember { mutableStateOf<Bitmap?>(null) }
    var portraitPreviewJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    val zoomState = rememberTransformableState { zoomChange, panChange, _ ->
        zoom = (zoom * zoomChange).coerceIn(1f, 5f)
        panX += panChange.x
        panY += panChange.y
    }

    suspend fun processPhoto(
        bitmap: Bitmap,
        forceMonochrome: Boolean = false,
        forcePortrait: Boolean = false,
        forceDigicam: Boolean = false,
        digicamStyle: String = "CCD"
    ) {
        progress = 0.04f
        status = "Analyzing Photo"
        processingDetail = "Detecting Portrait, Lighting And Scene"
        val analyzed = PhotoSceneAnalyzer.analyze(bitmap)
        val decision = when {
            forceMonochrome -> analyzed.copy(look = "LEICA_MONOCHROM", reason = "Monochrome rendering requested manually.")
            forcePortrait -> analyzed.copy(look = "LEICA_PORTRAIT", reason = "Portrait rendering selected manually.")
            forceDigicam -> analyzed.copy(
                look = when (digicamStyle) {
                    "FLASH" -> "DIGICAM_FLASH"
                    "Y2K" -> "DIGICAM_Y2K"
                    else -> "DIGICAM_CCD"
                },
                reason = "Digicam look selected manually."
            )
            else -> analyzed
        }
        analysis = decision
        appliedProfile = when (decision.look) {
            "LEICA_PORTRAIT" -> "Leica Portrait"
            "LEICA_LANDSCAPE" -> "Leica Landscape"
            "LEICA_NIGHT" -> "Leica Night"
            "LEICA_MONOCHROM" -> "Leica Monochrom"
            "DIGICAM_CCD" -> "Digicam CCD"
            "DIGICAM_FLASH" -> "Digicam Flash"
            "DIGICAM_Y2K" -> "Digicam Y2K"
            else -> "Leica Natural"
        }
        progress = 0.20f
        status = "Preparing Lightroom-Style Corrections"
        processingDetail = "Selecting A Non-Conflicting Tone And Color Profile"
        val result = withContext(Dispatchers.Default) {
            LocalPhotoEditor.edit(bitmap, decision.look, decision.prompt) { value, detail ->
                progress = value
                status = detail
                processingDetail = when {
                    detail.contains("exposure", true) || detail.contains("temperature", true) -> "Auto Exposure · White Balance"
                    detail.contains("tone", true) || detail.contains("highlight", true) -> "Tone Curve · Shadows · Highlights"
                    detail.contains("portrait", true) -> "Natural Skin Tone · Portrait Contrast"
                    detail.contains("landscape", true) -> "Landscape Color · Tonal Separation"
                    detail.contains("night", true) -> "Low-Light Tone · Highlight Protection"
                    detail.contains("monochrom", true) -> "Black-And-White Tone · Grayscale"
                    detail.contains("natural", true) || detail.contains("camera color", true) -> "Natural Color · Balanced Rendering"
                    else -> detail
                }
            }
        }
        enhanced = result.bitmap
        portraitPreviewJob?.cancel()
        portraitPreview?.takeIf { it !== result.bitmap }?.recycle()
        portraitPreview = null
        portraitMode = decision.look == "LEICA_PORTRAIT"
        digicamMode = decision.look.startsWith("DIGICAM_")
        if (portraitMode && !forceMonochrome) {
            val strength = portraitBlurStrength(portraitPreset)
            val scale = minOf(1f, 900f / maxOf(result.bitmap.width, result.bitmap.height))
            val previewBase = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    result.bitmap,
                    (result.bitmap.width * scale).toInt().coerceAtLeast(1),
                    (result.bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else result.bitmap.copy(Bitmap.Config.ARGB_8888, true)
            val previewApplied = withContext(Dispatchers.Default) {
                PortraitBokeh.applyInPlace(previewBase, strength)
            }
            portraitPreview = if (previewApplied) previewBase else {
                previewBase.recycle()
                null
            }
        }
        if (forceMonochrome) {
            hasBwApplied = true
        } else {
            colorEnhanced = result.bitmap
            hasMainApplied = true
            hasBwApplied = false
        }
        sliderPosition = 0.5f
        progress = 1f
        status = "Done"
        processingDetail = "${appliedProfile} applied · Ready to compare"
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !isProcessing) scope.launch {
            isProcessing = true
            progress = 0f
            status = "Opening Photo"
            processingDetail = "Reading Image And Orientation"
            try {
                val bitmap = loadPhoto(uri)
                original = bitmap
                enhanced = null
                portraitPreview?.recycle()
                portraitPreview = null
                portraitPreset = "Natural"
                portraitMode = false
                digicamMode = false
                portraitPreviewJob?.cancel()
                colorEnhanced = null
                analysis = null
                hasMainApplied = false
                hasBwApplied = false
                sliderPosition = 0.5f
                zoom = 1f; panX = 0f; panY = 0f
                if (bitmap == null) {
                    status = "Couldn't open this photo. Try another file."
                } else {
                    processPhoto(bitmap)
                }
            } catch (error: Exception) {
                status = "Couldn’t Process Photo"
            } finally {
                isProcessing = false
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Gold, onPrimary = Ink, background = Ink,
            surface = Color(0xFF20242B), onSurface = Color(0xFFF4F1EA), secondary = Gold
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF202733), Color(0xFF0D1016), Ink))).statusBarsPadding()
                .navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            GlassPanel(modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(28.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("OTDSLR", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, color = Color.White,
                        letterSpacing = 2.sp, textAlign = TextAlign.Center)
                }
            }

            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.fillMaxWidth().aspectRatio(0.96f)
                    .clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.035f))
                    .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.06f), GlassTint.copy(alpha = 0.20f))), RoundedCornerShape(24.dp))
                    .clickable(enabled = original != null) {
                        zoom = 1f
                        panX = 0f
                        panY = 0f
                        previewMode = "After"
                        showPreview = true
                    },
                contentAlignment = Alignment.Center
            ) {
                val source = original
                val result = portraitPreview ?: enhanced
                if (source != null && result != null) {
                    BoxWithConstraints(
                        Modifier.fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoom; scaleY = zoom
                                translationX = panX; translationY = panY
                            }
                            // Main-card tap opens fullscreen; gestures are intentionally
                            // reserved for the fullscreen preview to avoid accidental zoom.
                        
                    ) {
                        Image(
                            bitmap = result.asImageBitmap(),
                            contentDescription = "Edited Photo",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                        Image(
                            bitmap = source.asImageBitmap(),
                            contentDescription = "Original Photo Comparison",
                            modifier = Modifier.fillMaxSize().drawWithContent {
                                clipRect(right = size.width * sliderPosition) {
                                    this@drawWithContent.drawContent()
                                }
                            },
                            contentScale = ContentScale.Fit
                        )
                        Surface(
                            Modifier.align(Alignment.TopStart).padding(10.dp),
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text("Before", Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                        Surface(
                            Modifier.align(Alignment.TopEnd).padding(10.dp),
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text("After", Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                        Box(
                            Modifier.align(Alignment.CenterStart)
                                .offset(x = maxWidth * sliderPosition - 1.dp)
                                .width(2.dp).fillMaxHeight().background(Color.White)
                        )
                        Surface(
                            Modifier.align(Alignment.CenterStart)
                                .offset(x = maxWidth * sliderPosition - 18.dp)
                                .size(36.dp),
                            shape = CircleShape,
                            color = Color.White,
                            shadowElevation = 4.dp
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("↔", color = Ink, fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else if (source != null) {
                    Image(
                        bitmap = source.asImageBitmap(),
                        contentDescription = "Original Photo",
                        modifier = Modifier.fillMaxSize()
                            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = panX; translationY = panY }
                            .transformable(zoomState),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("OT", color = Gold, style = MaterialTheme.typography.displayLarge,
                            fontWeight = FontWeight.Light)
                        Text("＋", color = Muted, style = MaterialTheme.typography.headlineMedium)
                    }
                }


            }

            if (isProcessing) {
                Spacer(Modifier.height(12.dp))
                GlassPanel(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(status, color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("${(progress * 100).toInt().coerceIn(0, 100)}%", color = Gold, style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(Modifier.height(7.dp))
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                        color = Gold, trackColor = Color.White.copy(alpha = 0.18f)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(processingDetail, color = Muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    Text("Profile · $appliedProfile", color = Gold, style = MaterialTheme.typography.labelSmall)
                }
                }
            }

            Spacer(Modifier.height(12.dp))
            if (enhanced != null) {
                Text(
                    "${appliedProfile} APPLIED",
                    color = Gold,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    (analysis?.scene ?: "Photo") + "  ·  Exposure  ·  White Balance  ·  Tone Curve  ·  Color",
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
            }
            if (original != null && enhanced != null && !hasBwApplied) {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Auto", "Portrait", "Digicam").forEach { mode ->
                        val selected = when (mode) {
                            "Auto" -> !portraitMode && !digicamMode
                            "Portrait" -> portraitMode
                            else -> digicamMode
                        }
                        OutlinedButton(
                            onClick = {
                                val source = original ?: return@OutlinedButton
                                if (isProcessing) return@OutlinedButton
                                val choosePortrait = mode == "Portrait"
                                val chooseDigicam = mode == "Digicam"
                                if (choosePortrait == portraitMode && chooseDigicam == digicamMode) return@OutlinedButton
                                portraitPreviewJob?.cancel()
                                portraitPreview?.recycle()
                                portraitPreview = null
                                portraitMode = choosePortrait
                                digicamMode = chooseDigicam
                                scope.launch {
                                    isProcessing = true
                                    progress = 0f
                                    status = when {
                                        choosePortrait -> "Preparing Portrait Mode"
                                        chooseDigicam -> "Preparing Digicam Look"
                                        else -> "Returning To Auto"
                                    }
                                    processingDetail = "Selecting The Best Scene Profile"
                                    try {
                                        processPhoto(
                                            source,
                                            forcePortrait = choosePortrait,
                                            forceDigicam = chooseDigicam,
                                            digicamStyle = digicamStyle
                                        )
                                    }
                                    catch (error: Exception) { status = error.message ?: "Profile Selection Failed" }
                                    finally { isProcessing = false }
                                }
                            },
                            enabled = !isProcessing,
                            modifier = Modifier.weight(1f).height(44.dp).liquidTouch(),
                            shape = RoundedCornerShape(24.dp),
                            border = BorderStroke(1.dp, if (selected) Gold.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.18f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) Gold.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.035f),
                                contentColor = if (selected) Gold else Color.White.copy(alpha = 0.72f)
                            )
                        ) { Text(mode, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) }
                    }
                }
            }
            if (digicamMode && enhanced != null && !hasBwApplied) {
                GlassPanel(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Digicam Looks", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("MEITU-INSPIRED", color = Muted, style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf("CCD", "FLASH", "Y2K").forEach { style ->
                                val selected = digicamStyle == style
                                OutlinedButton(
                                    onClick = {
                                        if (selected || isProcessing) return@OutlinedButton
                                        digicamStyle = style
                                        val source = original ?: return@OutlinedButton
                                        scope.launch {
                                            isProcessing = true
                                            progress = 0f
                                            status = "Applying ${style} Digicam Look"
                                            processingDetail = "Rendering Compact-Camera Color Response"
                                            try {
                                                processPhoto(source, forceDigicam = true, digicamStyle = style)
                                            } catch (error: Exception) {
                                                status = error.message ?: "Digicam Look Failed"
                                            } finally {
                                                isProcessing = false
                                            }
                                        }
                                    },
                                    enabled = !isProcessing,
                                    modifier = Modifier.weight(1f).height(42.dp).liquidTouch(),
                                    shape = RoundedCornerShape(18.dp),
                                    border = BorderStroke(1.dp, if (selected) Gold.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.16f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (selected) Gold.copy(alpha = 0.17f) else Color.White.copy(alpha = 0.035f),
                                        contentColor = if (selected) Gold else Color.White.copy(alpha = 0.72f)
                                    ),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                ) { Text(style, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) }
                            }
                        }
                        Text(
                            when (digicamStyle) {
                                "FLASH" -> "Direct-flash contrast · crisp highlights · compact-camera feel"
                                "Y2K" -> "Warm nostalgic color · lively chroma · soft tonal roll-off"
                                else -> "Classic CCD color · punchy but natural contrast · clean detail"
                            },
                            color = Muted, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            if (portraitMode && enhanced != null && !hasBwApplied) {
                GlassPanel(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Portrait Blur", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("MEITU-INSPIRED", color = Muted, style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(9.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Soft Blur", "Natural", "Hasselblad Blur").forEach { preset ->
                                val selected = portraitPreset == preset
                                OutlinedButton(
                                    onClick = {
                                        if (selected || isProcessing) return@OutlinedButton
                                        portraitPreset = preset
                                        val base = enhanced ?: return@OutlinedButton
                                        portraitPreviewJob?.cancel()
                                        portraitPreviewJob = scope.launch {
                                            isProcessing = true
                                            status = "Rendering Portrait"
                                            processingDetail = "Refining Subject And Background Separation"
                                            try {
                                                val scale = minOf(1f, 900f / maxOf(base.width, base.height))
                                                val preview = if (scale < 1f) Bitmap.createScaledBitmap(
                                                    base, (base.width * scale).toInt().coerceAtLeast(1),
                                                    (base.height * scale).toInt().coerceAtLeast(1), true
                                                ) else base.copy(Bitmap.Config.ARGB_8888, true)
                                                val applied = withContext(Dispatchers.Default) {
                                                    PortraitBokeh.applyInPlace(preview, portraitBlurStrength(preset))
                                                }
                                                if (applied && portraitMode && portraitPreset == preset) {
                                                    portraitPreview?.takeIf { it !== base }?.recycle()
                                                    portraitPreview = preview
                                                } else {
                                                    preview.recycle()
                                                    if (!applied) {
                                                        status = "Portrait Subject Not Detected"
                                                        processingDetail = "Keeping The Edited Photo Unblurred"
                                                    }
                                                }
                                            } finally {
                                                isProcessing = false
                                            }
                                        }
                                    },
                                    enabled = !isProcessing,
                                    modifier = Modifier.weight(1f).heightIn(min = 42.dp).liquidTouch(),
                                    shape = RoundedCornerShape(15.dp),
                                    border = BorderStroke(1.dp, if (selected) Gold.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.16f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (selected) Gold.copy(alpha = 0.17f) else Color.White.copy(alpha = 0.035f),
                                        contentColor = if (selected) Gold else Color.White.copy(alpha = 0.72f)
                                    ),
                                    contentPadding = PaddingValues(horizontal = 3.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        when (preset) {
                                            "Soft Blur" -> "Soft"
                                            "Hasselblad Blur" -> "Hasselblad"
                                            else -> "Natural"
                                        },
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                        Text(
                            when (portraitPreset) {
                                "Soft Blur" -> "Gentle background separation · subtle falloff"
                                "Hasselblad Blur" -> "More pronounced optical-style falloff"
                                else -> "Balanced depth · soft transitions around hair and clothing"
                            },
                            color = Muted, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 7.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            if (!isProcessing && status != "Done" && original != null) {
                Text(status, color = Muted, style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center, maxLines = 1)
                Spacer(Modifier.height(8.dp))
            }
            Button(
                onClick = {
                    val source = original
                    if (source == null) {
                        picker.launch("image/*")
                    } else {
                        sliderPosition = 0.5f
                        zoom = 1f; panX = 0f; panY = 0f
                        scope.launch {
                            isProcessing = true
                            progress = 0f
                            status = "Starting Auto Edit"
                            processingDetail = "Preparing Image Pipeline"
                            try {
                                processPhoto(source)
                            } catch (error: Exception) {
                                status = error.message ?: "Photo Processing Failed. Please Try Again."
                            } finally {
                                isProcessing = false
                            }
                        }
                    }
                },
                enabled = !isProcessing && (original == null || !hasMainApplied),
                modifier = Modifier.fillMaxWidth().height(48.dp).liquidTouch(),
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.12f), Gold.copy(alpha = 0.42f)))),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp, pressedElevation = 2.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (hasMainApplied) Color.White.copy(alpha = 0.07f) else Color(0xFF8D806A).copy(alpha = 0.38f),
                    contentColor = if (hasMainApplied) Muted else Color.White,
                    disabledContainerColor = Color.White.copy(alpha = 0.07f),
                    disabledContentColor = Muted
                )
            ) {
                Text(when {
                    isProcessing -> "Processing…"
                    original == null -> "Choose Photo"
                    hasMainApplied -> "Applied"
                    else -> "Apply"
                }, fontWeight = FontWeight.Bold)
            }

            if (enhanced != null) {
                Spacer(Modifier.height(10.dp))
                TextButton(
                    onClick = {
                        if (isProcessing) return@TextButton
                        if (hasBwApplied) {
                            enhanced = colorEnhanced
                            hasBwApplied = false
                            status = "Monochrome Undone"
                            processingDetail = "Restored The Original Color Edit"
                            progress = 1f
                        } else {
                            val source = original ?: return@TextButton
                            scope.launch {
                                isProcessing = true
                                progress = 0f
                                status = "Applying Monochrome"
                                processingDetail = "Converting Luminance To Black And White"
                                try { processPhoto(source, forceMonochrome = true) }
                                catch (error: Exception) { status = error.message ?: "Monochrome Conversion Failed" }
                                finally { isProcessing = false }
                            }
                        }
                    },
                    enabled = !isProcessing,
                    modifier = Modifier.height(40.dp).then(Modifier.clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.055f))))
                        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f))), CircleShape)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = Gold,
                        disabledContentColor = Muted
                    )
                ) {
                    Text(
                        if (hasBwApplied) "Undo Monochrome" else "Make It To Monochrome",
                        fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val result = enhanced ?: return@Button
                        scope.launch {
                            isProcessing = true
                            status = "Saving Photo"
                            progress = 0.96f
                            processingDetail = "Writing Full-Quality Jpeg To Pictures/OTDSLR"
                            try {
                                val output = if (portraitMode && !hasBwApplied) {
                                    result.copy(Bitmap.Config.ARGB_8888, true).also { bitmap ->
                                        withContext(Dispatchers.Default) {
                                            PortraitBokeh.applyInPlace(bitmap, portraitBlurStrength(portraitPreset))
                                        }
                                    }
                                } else result
                                status = if (savePhoto(output)) "Saved" else "Couldn't save"
                                if (output !== result) output.recycle()
                                progress = if (status == "Saved") 1f else 0f
                                processingDetail = if (status == "Saved") "Saved To Pictures/OTDSLR" else "Please Try Saving Again"
                            } catch (_: Exception) {
                                status = "Couldn't save"
                            } finally {
                                isProcessing = false
                            }
                        }
                    },
                    enabled = !isProcessing,
                    modifier = Modifier.fillMaxWidth().height(50.dp).liquidTouch(),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Gold.copy(alpha = 0.45f), Color.White.copy(alpha = 0.12f)))),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp, pressedElevation = 2.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8D806A).copy(alpha = 0.38f), contentColor = Color.White)
                ) { Text("Save Photo", fontWeight = FontWeight.Bold) }
                TextButton(onClick = { picker.launch("image/*") }, enabled = !isProcessing, modifier = Modifier.clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.055f))))
                        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f))), CircleShape)) {
                    Text("Change Photo", color = Muted)
                }
            } else if (original != null) {
                TextButton(onClick = { picker.launch("image/*") }, enabled = !isProcessing) {
                    Text("Change Photo", color = Muted)
                }
            }

            Spacer(Modifier.height(8.dp))
        }

        if (showPreview && original != null) {
            Dialog(onDismissRequest = { showPreview = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                val sourcePhoto = original
                val editedPhoto = enhanced
                Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xF228303B), Color(0xF20A0B0D)))).statusBarsPadding().navigationBarsPadding().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Photo Preview", color = Color.White, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { showPreview = false }, modifier = Modifier.clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.055f))))
                        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f))), CircleShape)) { Text("Close", color = Gold) }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.Transparent), contentAlignment = Alignment.Center) {
                        val displayBitmap = if (previewMode == "Before" || editedPhoto == null) sourcePhoto else editedPhoto
                        Image(
                            bitmap = displayBitmap!!.asImageBitmap(),
                            contentDescription = "$previewMode Photo",
                            modifier = Modifier.fillMaxSize()
                                .pointerInput(displayBitmap) {
                                    detectTransformGestures { _, pan, zoomChange, _ ->
                                        zoom = (zoom * zoomChange).coerceIn(1f, 5f)
                                        panX += pan.x
                                        panY += pan.y
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = zoom
                                    scaleY = zoom
                                    translationX = panX
                                    translationY = panY
                                },
                            contentScale = ContentScale.Fit
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 24.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.07f)))).border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.52f), Color.White.copy(alpha = 0.10f))), CircleShape).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Before", "After").forEach { mode ->
                            Surface(onClick = { previewMode = mode; zoom = 1f; panX = 0f; panY = 0f }, modifier = Modifier.weight(1f), shape = CircleShape, color = if (previewMode == mode) Color.White.copy(alpha = 0.22f) else Color.Transparent) {
                                Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) { Text(mode, color = Color.White, fontWeight = if (previewMode == mode) FontWeight.Bold else FontWeight.Normal) }
                            }
                        }
                    }
                    Text("Pinch To Zoom", color = Color.White.copy(alpha = 0.62f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 10.dp, bottom = 20.dp))
                }
            }
        }
    }
}

