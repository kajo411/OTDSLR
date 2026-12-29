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
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.ui.viewinterop.AndroidView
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
    LaunchedEffect(showLiquidIntro) {
        if (showLiquidIntro) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    val assetLoader = WebViewAssetLoader.Builder()
                        .addPathHandler(
                            "/assets/",
                            WebViewAssetLoader.AssetsPathHandler(context)
                        )
                        .build()
                    WebView(context).apply {
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        isFocusable = false
                        isClickable = false
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        val introWebView = this
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun finishIntro() {
                                introWebView.post { showLiquidIntro = false }
                            }
                        }, "AndroidIntro")
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?
                            ): android.webkit.WebResourceResponse? {
                                return request?.url?.let { assetLoader.shouldInterceptRequest(it) }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript(
                                    "window.startLiquidIntro && window.startLiquidIntro()",
                                    null
                                )
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?,
                                error: android.webkit.WebResourceError?
                            ) {
                                super.onReceivedError(view, request, error)
                                if (request?.isForMainFrame == true) {
                                    introWebView.post { showLiquidIntro = false }
                                }
                            }
                        }
                        loadUrl("https://appassets.androidplatform.net/assets/liquid-intro/index.html")
                    }
                },
                update = {}
            )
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
}
