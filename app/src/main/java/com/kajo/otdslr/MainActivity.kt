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
            // A 12 MP processing ceiling keeps Apply responsive while preserving
            // ample detail for everyday sharing and printing.
            while (bounds.outWidth / sample > 4608 ||
                bounds.outHeight / sample > 4608 ||
                (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 12_000_000L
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
    val glassMotion = rememberInfiniteTransition(label = "glass-surface-motion")
    val rimGlow by glassMotion.animateFloat(
        initialValue = 0.035f,
        targetValue = 0.105f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "glass-rim-glow"
    )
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
                                listOf(Color.White.copy(alpha = rimGlow), Color.Transparent)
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
private fun GlassTabs(
    options: List<String>,
    selected: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 42.dp
) {
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    val haptic = LocalHapticFeedback.current
    val animatedIndex by androidx.compose.animation.core.animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "glass-tab-lens"
    )
    BoxWithConstraints(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.075f))
            .border(1.dp, Color.White.copy(alpha = 0.19f), CircleShape)
            .padding(3.dp)
            .height(height)
    ) {
        val segmentWidth = maxWidth / options.size
        Box(
            Modifier
                .offset(x = segmentWidth * animatedIndex)
                .width(segmentWidth)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.31f),
                            Color(0xFFB9D8F5).copy(alpha = 0.17f),
                            Color.White.copy(alpha = 0.10f)
                        )
                    )
                )
                .border(1.dp, Color.White.copy(alpha = 0.40f), CircleShape)
        )
        Row(Modifier.fillMaxSize()) {
            options.forEach { option ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .liquidTouch()
                        .clickable {
                            if (option != selected) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSelected(option)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        option,
                        color = if (option == selected) Color.White else Color.White.copy(alpha = 0.62f),
                        fontWeight = if (option == selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassMainTabBar(selected: String, onSelected: (String) -> Unit, modifier: Modifier = Modifier) {
    val tabs = listOf("Edit", "Looks", "Export")
    val icons = listOf("✎", "◈", "⇧")
    val haptic = LocalHapticFeedback.current
    val index by androidx.compose.animation.core.animateFloatAsState(
        targetValue = tabs.indexOf(selected).coerceAtLeast(0).toFloat(),
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "glass-main-tabs"
    )
    BoxWithConstraints(modifier.height(70.dp).clip(RoundedCornerShape(30.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF39424F).copy(alpha = 0.82f), Color(0xFF151A22).copy(alpha = 0.94f), Color(0xFF667487).copy(alpha = 0.34f))))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.52f), Color.White.copy(alpha = 0.12f), GlassTint.copy(alpha = 0.30f))), RoundedCornerShape(30.dp))
        .padding(5.dp)) {
        val segment = maxWidth / tabs.size
        Box(Modifier.offset(x = segment * index).width(segment).fillMaxHeight().clip(RoundedCornerShape(25.dp))
            .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.34f), Color(0xFFB9D8F5).copy(alpha = 0.19f), Color.White.copy(alpha = 0.10f))))
            .border(1.dp, Color.White.copy(alpha = 0.46f), RoundedCornerShape(25.dp)))
        Row(Modifier.fillMaxSize()) {
            tabs.forEachIndexed { i, tab ->
                Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(25.dp)).liquidTouch().clickable {
                    if (selected != tab) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onSelected(tab) }
                }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(icons[i], color = Color.White.copy(alpha = if (selected == tab) 1f else 0.68f), fontSize = 21.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(tab, color = Color.White.copy(alpha = if (selected == tab) 1f else 0.62f), fontSize = 11.sp,
                        fontWeight = if (selected == tab) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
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
    var colorEnhanced by remember { mutableStateOf<Bitmap?>(null) }
    var autoEdited by remember { mutableStateOf<Bitmap?>(null) }
    var selectedHasselbladFilter by remember { mutableStateOf("Auto") }
    var analysis by remember { mutableStateOf<SceneDecision?>(null) }
    var autoAnalysis by remember { mutableStateOf<SceneDecision?>(null) }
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
    var selectedMainTab by remember { mutableStateOf("Edit") }
    var showLiquidIntro by remember { mutableStateOf(true) }
    val introProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        introProgress.animateTo(1f, tween(durationMillis = 1250, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        delay(180)
        showLiquidIntro = false
    }
    val scope = rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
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
        val analyzed = autoAnalysis ?: PhotoSceneAnalyzer.analyze(bitmap).also { autoAnalysis = it }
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
        status = "Preparing Camera-Style Corrections"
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
        portraitMode = decision.look == "LEICA_PORTRAIT"
        digicamMode = decision.look.startsWith("DIGICAM_")
        if (forceMonochrome) {
            hasBwApplied = true
        } else {
            autoEdited = result.bitmap
            colorEnhanced = result.bitmap
            selectedHasselbladFilter = "Auto"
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
                portraitMode = false
                digicamMode = false
                colorEnhanced = null
                autoEdited = null
                selectedHasselbladFilter = "Auto"
                analysis = null
                autoAnalysis = null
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
        Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF202733), Color(0xFF0D1016), Ink))).statusBarsPadding()
                .navigationBarsPadding().animateContentSize(
                    animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 300f)
                ).verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            GlassPanel(modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(28.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("OTDSLR", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, color = Color.White,
                        letterSpacing = 2.sp, textAlign = TextAlign.Center)
                }
            }

            if (selectedMainTab != "Looks") {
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
                val result = enhanced
                if (source != null && result != null) {
                    BoxWithConstraints(
                        Modifier.fillMaxSize().pointerInput(source, result) {
                            detectDragGestures(
                                onDragStart = { point -> sliderPosition = (point.x / size.width).coerceIn(0f, 1f) },
                                onDrag = { change, _ ->
                                    sliderPosition = (change.position.x / size.width).coerceIn(0f, 1f)
                                    change.consume()
                                }
                            )
                        }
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
                            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = panX; translationY = panY },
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
            }

            if (selectedMainTab == "Looks") {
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
                GlassTabs(
                    options = listOf("Auto", "Portrait", "Digicam"),
                    selected = when {
                        portraitMode -> "Portrait"
                        digicamMode -> "Digicam"
                        else -> "Auto"
                    },
                    onSelected = { mode ->
                        val source = original ?: return@GlassTabs
                        if (isProcessing) return@GlassTabs
                        val choosePortrait = mode == "Portrait"
                        val chooseDigicam = mode == "Digicam"
                        if (choosePortrait == portraitMode && chooseDigicam == digicamMode) return@GlassTabs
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
                                processPhoto(source, forcePortrait = choosePortrait, forceDigicam = chooseDigicam, digicamStyle = digicamStyle)
                            } catch (error: Exception) {
                                status = error.message ?: "Profile Selection Failed"
                            } finally {
                                isProcessing = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    height = 44.dp
                )
            }
            if (enhanced != null && hasMainApplied && !hasBwApplied) {
                GlassPanel(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Hasselblad Filters", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("3 COLOR LOOKS", color = Muted, style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(10.dp))
                        GlassTabs(
                            options = listOf("Auto", "Natural", "Radiant", "Deep"),
                            selected = selectedHasselbladFilter,
                            onSelected = { preset ->
                                if (isProcessing || preset == selectedHasselbladFilter) return@GlassTabs
                                val base = autoEdited ?: return@GlassTabs
                                if (preset == "Auto") {
                                    enhanced = base
                                    colorEnhanced = base
                                    selectedHasselbladFilter = "Auto"
                                    status = "Auto Result Restored"
                                    processingDetail = "Original AI Scene Correction"
                                    return@GlassTabs
                                }
                                scope.launch {
                                    isProcessing = true
                                    progress = 0.05f
                                    status = "Applying $preset Filter"
                                    processingDetail = "Refining Tone, Contrast And Color"
                                    try {
                                        val rendered = withContext(Dispatchers.Default) {
                                            HasselbladFilterEditor.apply(base, preset) { fraction ->
                                                progress = 0.05f + fraction * 0.90f
                                            }
                                        }
                                        enhanced = rendered
                                        colorEnhanced = rendered
                                        selectedHasselbladFilter = preset
                                        progress = 1f
                                        status = "Done"
                                        processingDetail = "$preset filter applied · Ready to compare"
                                    } catch (error: Exception) {
                                        status = error.message ?: "Preset Could Not Be Applied"
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            height = 44.dp
                        )
                        Text(
                            when (selectedHasselbladFilter) {
                                "Radiant" -> "Rich but controlled color · luminous highlights"
                                "Deep" -> "Dense tones · gentle contrast · restrained saturation"
                                "Natural" -> "Balanced color · natural skin tones"
                                else -> "Original AI scene correction"
                            },
                            color = Muted, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            if (digicamMode && enhanced != null && !hasBwApplied) {
                GlassPanel(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Digicam Looks", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("COMPACT CAMERA COLOR", color = Muted, style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(10.dp))
                        GlassTabs(
                            options = listOf("CCD", "FLASH", "Y2K"),
                            selected = digicamStyle,
                            onSelected = { style ->
                                if (style == digicamStyle || isProcessing) return@GlassTabs
                                digicamStyle = style
                                val source = original ?: return@GlassTabs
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
                            modifier = Modifier.fillMaxWidth(),
                            height = 42.dp
                        )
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
            }
            if (enhanced != null) {
                TextButton(
                    onClick = {
                        if (isProcessing) return@TextButton
                        if (hasBwApplied) {
                            enhanced = colorEnhanced
                            hasBwApplied = false
                            status = "Color Restored"
                            processingDetail = "Original Color Edit Restored"
                        } else {
                            val source = original ?: return@TextButton
                            scope.launch {
                                isProcessing = true
                                try {
                                    processPhoto(source, forceMonochrome = true)
                                } catch (error: Exception) {
                                    status = error.message ?: "Monochrome Failed"
                                } finally {
                                    isProcessing = false
                                }
                            }
                        }
                    },
                    enabled = !isProcessing,
                    modifier = Modifier.fillMaxWidth().height(42.dp).liquidTouch()
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.055f))))
                        .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                ) {
                    Text(if (hasBwApplied) "Restore Color" else "Monochrome", color = Gold)
                }
            }
            if (selectedMainTab == "Edit") {
            Spacer(Modifier.height(10.dp))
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
            }

            if (selectedMainTab == "Export" && enhanced != null) {
                Spacer(Modifier.height(10.dp))
                GlassPanel(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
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
                    modifier = Modifier.height(40.dp).liquidTouch().then(Modifier.clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.055f))))
                        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f))), CircleShape)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = Gold,
                        disabledContentColor = Muted
                    )
                ) {
                    Text(
                        if (hasBwApplied) "Color" else "Monochrome",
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
                                status = if (savePhoto(result)) "Saved" else "Couldn't save"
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
                TextButton(onClick = { picker.launch("image/*") }, enabled = !isProcessing, modifier = Modifier.fillMaxWidth().liquidTouch().clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.055f))))
                        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f))), CircleShape)) {
                    Text("Change Photo", color = Muted)
                }
                }
                }
            } else if (original != null) {
                GlassPanel(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                    TextButton(onClick = { picker.launch("image/*") }, enabled = !isProcessing,
                        modifier = Modifier.fillMaxWidth().liquidTouch()) {
                        Text("Change Photo", color = Muted)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
        GlassMainTabBar(selectedMainTab, { selectedMainTab = it },
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 12.dp))

        if (showLiquidIntro) {
            // Native Compose interpretation of the Liquid Glass Sweep:
            // gather the page, send a coloured refractive-looking wave across it,
            // then release the real editor underneath. The original web effect uses
            // WebGL2/View Transitions; this keeps the motion native and dependency-free.
            val sweepProgress = ((introProgress.value - 0.16f) / 0.76f).coerceIn(0f, 1f)
            val gather = (1f - (introProgress.value / 0.22f).coerceIn(0f, 1f))
            val introMotion = rememberInfiniteTransition(label = "intro-liquid-motion")
            val rimPulse by introMotion.animateFloat(
                initialValue = 0.10f,
                targetValue = 0.30f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1450, easing = LinearEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                ),
                label = "intro-rim-pulse"
            )
            BoxWithConstraints(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        alpha = 1f - introProgress.value
                        scaleX = 1f - gather * 0.018f
                        scaleY = 1f - gather * 0.012f
                        rotationZ = -gather * 0.45f
                    }
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF273E59), Color(0xFF172536), Color(0xFF090D14)),
                            center = Offset(maxWidth.value * 0.72f, maxHeight.value * 0.22f),
                            radius = maxWidth.value * 1.55f
                        )
                    )
            ) {
                // Ambient colour gives the clear glass something to bend, as the source recommends.
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF2F6BFF).copy(alpha = 0.18f),
                                Color(0xFF18C8FF).copy(alpha = 0.10f),
                                Color.Transparent
                            ),
                            center = Offset(maxWidth.value * (0.18f + sweepProgress * 0.68f), maxHeight.value * 0.48f),
                            radius = maxWidth.value * 0.9f
                        )
                    )
                )

                // The page gathers towards the outgoing edge before the wave crosses.
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF090D14).copy(alpha = 0.04f),
                                Color(0xFF02050A).copy(alpha = 0.34f * gather),
                                Color.Transparent
                            ),
                            start = Offset.Zero,
                            end = Offset(maxWidth.value * 0.9f, maxHeight.value)
                        )
                    )
                )

                // Wide soft wake + narrow bright crest reproduce the Sweep's layered wave.
                Box(
                    Modifier
                        .offset(x = maxWidth * (sweepProgress * 1.85f - 0.92f))
                        .width(maxWidth * 0.86f)
                        .fillMaxHeight()
                        .graphicsLayer { rotationZ = -11f }
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color(0xFF1747B8).copy(alpha = 0.04f + rimPulse * 0.12f),
                                    Color(0xFF2F6BFF).copy(alpha = 0.22f),
                                    Color(0xFF18C8FF).copy(alpha = 0.28f),
                                    Color(0xFF19E0C4).copy(alpha = 0.13f),
                                    Color.Transparent
                                )
                            ),
                            RoundedCornerShape(50.dp)
                        )
                )
                Box(
                    Modifier
                        .offset(x = maxWidth * (sweepProgress * 1.85f - 0.92f) + maxWidth * 0.30f)
                        .width(maxWidth * 0.12f)
                        .fillMaxHeight()
                        .graphicsLayer { rotationZ = -11f }
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.10f),
                                    Color(0xFFBCEEFF).copy(alpha = 0.44f + rimPulse * 0.18f),
                                    Color.White.copy(alpha = 0.20f),
                                    Color.Transparent
                                )
                            ),
                            RoundedCornerShape(50.dp)
                        )
                )

                // Small moving glints travel just ahead of the wave front.
                for (i in 0..9) {
                    Box(
                        Modifier
                            .offset(
                                x = maxWidth * (sweepProgress * 1.78f - 0.78f) + (i * 13).dp,
                                y = maxHeight * (0.08f + (i % 5) * 0.19f)
                            )
                            .size((2 + (i % 3)).dp)
                            .background(Color.White.copy(alpha = (0.18f + rimPulse * 0.42f) * (1f - gather)), CircleShape)
                    )
                }

                GlassPanel(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 42.dp)
                        .fillMaxWidth()
                        .height(154.dp)
                        .graphicsLayer {
                            val reveal = introProgress.value
                            scaleX = 0.88f + reveal * 0.12f
                            scaleY = 0.92f + reveal * 0.08f
                            alpha = (1f - reveal * 0.34f).coerceIn(0f, 1f)
                            translationY = -gather * 9f
                        },
                    shape = RoundedCornerShape(34.dp)
                ) {
                    // Side-lit highlight moves over the glass rather than staying at the top.
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.02f),
                                    Color(0xFFBCEEFF).copy(alpha = 0.10f + rimPulse * 0.12f),
                                    Color.White.copy(alpha = 0.025f)
                                ),
                                start = Offset(maxWidth.value * sweepProgress, 0f),
                                end = Offset(maxWidth.value * sweepProgress + 360f, maxHeight.value)
                            )
                        )
                    )
                    Column(
                        Modifier.fillMaxSize().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            "OTDSLR",
                            color = Color.White,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 4.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Natural light. Camera character.",
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
        if (showPreview && original != null) {
            Dialog(onDismissRequest = {
                showPreview = false
                zoom = 1f
                panX = 0f
                panY = 0f
            }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                val sourcePhoto = original
                val editedPhoto = enhanced
                Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xF228303B), Color(0xF20A0B0D)))).statusBarsPadding().navigationBarsPadding().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Photo Preview", color = Color.White, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { showPreview = false }, modifier = Modifier.liquidTouch().clip(CircleShape)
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
                    GlassTabs(
                        options = listOf("Before", "After"),
                        selected = previewMode,
                        onSelected = { mode -> previewMode = mode; zoom = 1f; panX = 0f; panY = 0f },
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 24.dp),
                        height = 44.dp
                    )
                    Text("Pinch To Zoom", color = Color.White.copy(alpha = 0.62f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 10.dp, bottom = 20.dp))
                }
            }
        }
    }
}

