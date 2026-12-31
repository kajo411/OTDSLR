package com.kajo.otdslr

import android.content.ContentValues
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import android.util.Base64
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    // All work that reads the currently selected photo is a child of this job.
    // Switching photos cancels and joins it before any source bitmap is released.
    private var photoWorkJob = SupervisorJob(scope.coroutineContext[Job])
    private val photoScope: CoroutineScope
        get() = CoroutineScope(scope.coroutineContext + photoWorkJob)
    // Serialize picker callbacks so two rapid selections cannot both replace
    // photoWorkJob and release bitmaps while the other replacement is active.
    private val photoSwitchMutex = Mutex()
    private var webView: WebView? = null
    // Keep the JavaScript interface strongly referenced for the WebView lifetime.
    private val nativeBridge = NativeBridge()
    private var originalBitmap: Bitmap? = null
    private var originalPhotoUri: Uri? = null
    private var originalSourceWidth: Int = 0
    private var originalSourceHeight: Int = 0
    private var lastRelightRequest: RelightRequest? = null
    private var editedBitmap: Bitmap? = null
    private var presetBaseBitmap: Bitmap? = null
    private var intelligenceColorRequestId = 0
    private var editedLookName: String = "Original"
    private var editedIntelligenceColorMode: String? = null
    private var relightBitmap: Bitmap? = null
    private var relightBaseBitmap: Bitmap? = null
    private var relightJob: Job? = null
    // Invalidates in-flight relight renders when the UI clears the relight result.
    private val relightGeneration = AtomicInteger(0)
    private val relightRequestLock = Any()
    private data class RelightRequest(val strength: Float, val previewOnly: Boolean, val lightX: Float, val lightY: Float, val softness: Float, val falloff: Float, val ambient: Float, val backgroundDim: Float = 0.065f, val directFlash: Boolean = false)
    private var pendingRelightRequest: RelightRequest? = null
    private val pageReady = AtomicBoolean(false)
    private val reactReady = mutableStateOf(false)
    private val startupMessage = mutableStateOf("Starting OTDSLR…")
    private val debugLines = mutableListOf<String>()
    private val debugLock = Any()
    private var debugLogFile: File? = null
    private var publicDebugLogUri: Uri? = null

    private val galleryPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode != RESULT_OK || uri == null) {
            logDebug("PHOTO_PICKER", "Gallery picker cancelled or returned no image")
            dispatch("onPhotoCancelled", "null")
        } else {
            logDebug("PHOTO_PICKER", "Gallery returned URI; decoding started")
            handlePickedPhoto(uri)
        }
    }

    private fun handlePickedPhoto(uri: Uri) {
        scope.launch {
            photoSwitchMutex.withLock {
            dispatch("onBusy", JSONObject().put("busy", true).toString())
            try {
                // Do not recycle or replace a source bitmap while an edit, relight,
                // preview encode, or export is still reading it.
                photoWorkJob.cancelAndJoin()
                val decoded = withContext(Dispatchers.IO) { decodePhoto(uri) }
                logDebug("PHOTO_DECODE", if (decoded == null) "Decode failed" else "Decoded ${decoded.width}x${decoded.height}")
                if (decoded == null) {
                    photoWorkJob = SupervisorJob(scope.coroutineContext[Job])
                    dispatch("onError", JSONObject().put("message", "Couldn't open this photo. Try another image.").toString())
                } else {
                    releasePhotoBitmaps()
                    photoWorkJob = SupervisorJob(scope.coroutineContext[Job])
                    originalBitmap = decoded
                    originalPhotoUri = uri
                    val sourceBounds = withContext(Dispatchers.IO) { readPhotoDimensions(uri) }
                    originalSourceWidth = sourceBounds.first
                    originalSourceHeight = sourceBounds.second
                    lastRelightRequest = null
                    editedBitmap = null
                    editedLookName = "Original"
                    editedIntelligenceColorMode = null
                    val preview = withContext(Dispatchers.IO) { bitmapDataUrl(decoded, 2048, 88) }
                    dispatch("onPhotoSelected", JSONObject()
                        .put("dataUrl", preview)
                        .put("width", decoded.width)
                        .put("height", decoded.height)
                        .toString())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logDebug("PHOTO_DECODE_ERROR", "${error.javaClass.simpleName}: ${error.message}")
                android.util.Log.e("OTDSLR", "Could not load selected photo", error)
                dispatch("onError", JSONObject().put("message", "Couldn't open this photo. Try another image.").toString())
            } finally {
                dispatch("onBusy", JSONObject().put("busy", false).toString())
            }
            }
        }
    }

    private fun launchGalleryPicker() {
        val galleryIntent = Intent(Intent.ACTION_PICK).apply {
            setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
        }
        try {
            logDebug("PHOTO_PICKER", "Launching chooser for installed gallery apps")
            galleryPicker.launch(Intent.createChooser(galleryIntent, "Choose a gallery app"))
        } catch (error: ActivityNotFoundException) {
            logDebug("PHOTO_PICKER_FALLBACK", "No ACTION_PICK gallery handler; trying ACTION_GET_CONTENT")
            launchGetContentFallback()
        } catch (error: Exception) {
            logDebug("PHOTO_PICKER_ERROR", "${error.javaClass.simpleName}: ${error.message}")
            android.util.Log.e("OTDSLR", "Gallery picker launch failed", error)
            launchGetContentFallback()
        }
    }

    private fun launchGetContentFallback() {
        try {
            val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            galleryPicker.launch(Intent.createChooser(fallback, "Choose a photo"))
            logDebug("PHOTO_PICKER", "ACTION_GET_CONTENT fallback launched")
        } catch (error: Exception) {
            logDebug("PHOTO_PICKER_ERROR", "Fallback failed: ${error.javaClass.simpleName}: ${error.message}")
            android.util.Log.e("OTDSLR", "Photo picker fallback failed", error)
            dispatch("onError", JSONObject().put("message", "No photo gallery app is available on this device.").toString())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NeuralDenoiseEngine.initialize(applicationContext)
        initializeDebugLogStorage()
        logDebug("APP_START", "========== OTDSLR session started ==========")
        logDebug("APP", "OTDSLR started; Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}); device=${Build.MANUFACTURER} ${Build.MODEL}")
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        setContent {
            Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        webView = this
                        setBackgroundColor(android.graphics.Color.BLACK)
                        setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.setSupportMultipleWindows(false)
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                val line = "${message.message()} [${message.sourceId()}:${message.lineNumber()}]"
                                logDebug(if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) "JS_ERROR" else "JS_CONSOLE", line)
                                android.util.Log.e("OTDSLR-WebView", line)
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                                super.onReceivedError(view, request, error)
                                if (request.isForMainFrame) {
                                    runOnUiThread { startupMessage.value = "Page load error: ${error.description}" }
                                }
                                logDebug("WEBVIEW_LOAD_ERROR", "code=${error.errorCode}; description=${error.description}; url=${request.url}")
                                android.util.Log.e("OTDSLR-WebView", "Load error ${error.errorCode}: ${request.url}")
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                                super.onReceivedHttpError(view, request, response)
                                logDebug("WEBVIEW_HTTP_ERROR", "status=${response.statusCode}; url=${request.url}")
                                android.util.Log.e("OTDSLR-WebView", "HTTP ${response.statusCode}: ${request.url}")
                                if (response.statusCode >= 400) {
                                    runOnUiThread { startupMessage.value = "Asset HTTP ${response.statusCode}: ${request.url.lastPathSegment}" }
                                }
                            }

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                                assetLoader.shouldInterceptRequest(request.url)

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                return request.url.host != "appassets.androidplatform.net"
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                logDebug("WEBVIEW", "Page started: $url")
                                runOnUiThread { startupMessage.value = "Loading local interface…" }
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                pageReady.set(true)
                                logDebug("WEBVIEW", "Page finished: $url")
                                runOnUiThread { startupMessage.value = "Page loaded. Waiting for React…" }
                                dispatch("onNativeReady", "{}")
                                view.postDelayed({
                                    view.evaluateJavascript("(document.getElementById('root')?.children.length || 0).toString()") { result ->
                                        if (result == "\"0\"") {
                                            logDebug("REACT_STARTUP", "React root stayed empty after page load")
                                            android.util.Log.e("OTDSLR-WebView", "React root stayed empty after page load")
                                            view.loadDataWithBaseURL(
                                                "https://appassets.androidplatform.net/",
                                                "<!doctype html><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><body style=\"margin:0;background:#000;color:#eee;font:15px system-ui;display:grid;place-items:center;min-height:100vh;text-align:center\"><main style=\"padding:28px\"><h2>OTDSLR couldn't start</h2><p>The app UI did not finish loading.</p><button onclick=\"location.reload()\" style=\"padding:12px 20px;border:0;border-radius:12px\">Try again</button></main></body>",
                                                "text/html", "UTF-8", null
                                            )
                                        }
                                    }
                                }, 1400)
                            }
                        }
                        addJavascriptInterface(nativeBridge, "OTDSLR")
                        logDebug("WEBVIEW", "Loading local React entry point")
                        loadUrl("https://appassets.androidplatform.net/assets/react-ui/index.html")
                    }
                },
                update = { webView = it }
            )
            if (!reactReady.value) {
                Column(modifier = Modifier.align(Alignment.Center).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("OTDSLR", color = Color.White)
                    Text("Initializing app", color = Color.LightGray)
                }
            }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        logDebug("LIFECYCLE", "MainActivity onStart")
    }

    override fun onResume() {
        super.onResume()
        logDebug("LIFECYCLE", "MainActivity onResume")
    }

    override fun onPause() {
        logDebug("LIFECYCLE", "MainActivity onPause")
        super.onPause()
    }

    override fun onStop() {
        logDebug("LIFECYCLE", "MainActivity onStop")
        super.onStop()
    }

    override fun onDestroy() {
        logDebug("LIFECYCLE", "MainActivity onDestroy")
        pageReady.set(false)
        reactReady.value = false
        webView?.apply {
            removeJavascriptInterface("OTDSLR")
            stopLoading()
            destroy()
        }
        webView = null
        // Cancel first, then release image memory only after all child work has
        // completed; synchronous native pixel loops may finish before observing cancel.
        scope.coroutineContext[Job]?.invokeOnCompletion { releasePhotoBitmaps() }
        scope.cancel()
        super.onDestroy()
    }

    private fun releasePhotoBitmaps() {
        val owned = arrayOf(originalBitmap, editedBitmap, presetBaseBitmap, relightBitmap, relightBaseBitmap)
        owned.forEachIndexed { index, bitmap ->
            if (bitmap != null && owned.take(index).none { it === bitmap } && !bitmap.isRecycled) {
                runCatching { bitmap.recycle() }
            }
        }
        originalBitmap = null
        editedBitmap = null
        presetBaseBitmap = null
        relightBitmap = null
        relightBaseBitmap = null
        originalPhotoUri = null
        originalSourceWidth = 0
        originalSourceHeight = 0
        lastRelightRequest = null
        editedLookName = "Original"
        editedIntelligenceColorMode = null
    }

    private inner class NativeBridge {
        @JavascriptInterface fun reactReady() {
            logDebug("BRIDGE", "React reported ready")
            runOnUiThread { reactReady.value = true }
        }

        @JavascriptInterface fun log(message: String, level: String) {
            logDebug(level.take(32), message.take(2000))
        }

        @JavascriptInterface fun getDebugLog(): String = buildDebugLog()

        @JavascriptInterface fun copyDebugLog() {
            copyDebugLogToClipboard()
        }

        @JavascriptInterface fun choosePhoto() {
            logDebug("PHOTO_PICKER", "Choose photo requested from React")
            // Defer until the JavaScript bridge callback has returned to avoid
            // launching an ActivityResult contract from the bridge thread.
            runOnUiThread {
                webView?.post { launchGalleryPicker() } ?: launchGalleryPicker()
            }
        }

        @JavascriptInterface fun clearRelightBase() {
            // Invalidate any render already running before clearing its published result.
            // Do not recycle here: a native render/export may still hold a local reference.
            relightGeneration.incrementAndGet()
            relightJob?.cancel()
            synchronized(relightRequestLock) {
                pendingRelightRequest = null
                relightJob = null
            }
            relightBitmap = null
            relightBaseBitmap = null
            lastRelightRequest = null
            logDebug("RELIGHT", "Relight result cleared; in-flight renders invalidated safely")
        }

        @JavascriptInterface fun applyPhoto(look: String) {
            relightJob?.cancel()
            photoScope.launch {
                val source = originalBitmap
                if (source == null) {
                    dispatch("onError", JSONObject().put("message", "Choose a photo first.").toString())
                    return@launch
                }
                logDebug("PROCESS", "Apply requested; look=$look; source=${source.width}x${source.height}")
                dispatch("onBusy", JSONObject().put("busy", true).toString())
                try {
                    dispatch("onProgress", JSONObject().put("progress", 0.03).put("detail", "Preparing photo").toString())
                    dispatch("onProgress", JSONObject().put("progress", 0.08).put("detail", "AI analyzing scene and image noise").toString())
                    val preferredFamily = when (look) {
                        "AI_HASSELBLAD" -> "HASSELBLAD"
                        "AI_NIKON_Z9" -> "NIKON_Z9"
                        "AI_LEICA" -> "LEICA"
                        else -> null
                    }
                    // Analyze every source photo, even when the user chooses a fixed color look.
                    // The selected look remains untouched for manual presets; noise diagnostics
                    // are retained for the adaptive denoise stage and troubleshooting.
                    val aiDecision = withContext(Dispatchers.Default) {
                        PhotoSceneAnalyzer.analyze(source, preferredFamily)
                    }
                    val noise = aiDecision.noise
                    logDebug(
                        "AI_NOISE",
                        "level=${noise?.level}; luma=${noise?.luminanceNoise}; chroma=${noise?.chromaNoise}; confidence=${noise?.confidence}; flatPatches=${noise?.flatPatchRatio}"
                    )
                    val selectedLook = when (look) {
                        "Auto", "AI_HASSELBLAD", "AI_NIKON_Z9", "AI_LEICA" -> aiDecision.look
                        else -> when (look) {
                            "Natural" -> "NATURAL"
                            "Portrait" -> "LEICA_PORTRAIT"
                            "Night" -> "LEICA_NIGHT"
                            "Landscape" -> "LEICA_LANDSCAPE"
                            "Monochrom" -> "LEICA_MONOCHROM"
                            "CCD" -> "DIGICAM_CCD"
                            "Flash" -> "DIGICAM_FLASH"
                            "Y2K" -> "DIGICAM_Y2K"
                            "HASSELBLAD_NATURAL_COLOR" -> "HASSELBLAD_NATURAL_COLOR"
                            "HASSELBLAD_PORTRAIT" -> "HASSELBLAD_PORTRAIT"
                            "HASSELBLAD_LANDSCAPE" -> "HASSELBLAD_LANDSCAPE"
                            "HASSELBLAD_BW" -> "HASSELBLAD_BW"
                            "NIKON_Z9_STANDARD" -> "NIKON_Z9_STANDARD"
                            "NIKON_Z9_NEUTRAL" -> "NIKON_Z9_NEUTRAL"
                            "NIKON_Z9_VIVID" -> "NIKON_Z9_VIVID"
                            "NIKON_Z9_PORTRAIT" -> "NIKON_Z9_PORTRAIT"
                            "NIKON_Z9_RICH_TONE_PORTRAIT" -> "NIKON_Z9_RICH_TONE_PORTRAIT"
                            "NIKON_Z9_LANDSCAPE" -> "NIKON_Z9_LANDSCAPE"
                            "NIKON_Z9_FLAT" -> "NIKON_Z9_FLAT"
                            "NIKON_Z9_MONOCHROME" -> "NIKON_Z9_MONOCHROME"
                            "LEICA_CAMERA_STANDARD" -> "LEICA_CAMERA_STANDARD"
                            "LEICA_CAMERA_NATURAL" -> "LEICA_CAMERA_NATURAL"
                            "LEICA_CAMERA_VIVID" -> "LEICA_CAMERA_VIVID"
                            "LEICA_CAMERA_MONOCHROME" -> "LEICA_CAMERA_MONOCHROME"
                            "LEICA_CAMERA_MONOCHROME_HC" -> "LEICA_CAMERA_MONOCHROME_HC"
                            else -> "NATURAL"
                        }
                    }
                    val result = withContext(Dispatchers.Default) {
                        LocalPhotoEditor.edit(applicationContext, source, selectedLook, autoMode = false) { progress, detail ->
                            runOnUiThread {
                                dispatch("onProgress", JSONObject()
                                    .put("progress", progress)
                                    .put("detail", detail)
                                    .toString())
                            }
                        }
                    }
                    logDebug("PROCESS", "Edit-only processing complete; output=${result.bitmap.width}x${result.bitmap.height}; look=$selectedLook")
                    editedBitmap?.recycle()
                    presetBaseBitmap?.takeIf { it !== editedBitmap && !it.isRecycled }?.recycle()
                    editedBitmap = result.bitmap
                    presetBaseBitmap = result.bitmap
                    editedLookName = selectedLook
                    editedIntelligenceColorMode = null
                    val preview = withContext(Dispatchers.IO) { bitmapDataUrl(result.bitmap, 2048, 90) }
                    dispatch("onPhotoApplied", JSONObject()
                        .put("dataUrl", preview)
                        .put("look", selectedLook)
                        .put("width", result.bitmap.width)
                        .put("height", result.bitmap.height)
                        .toString())
                } catch (error: Exception) {
                    logDebug("PROCESS_ERROR", "${error.javaClass.simpleName}: ${error.message}")
                    android.util.Log.e("OTDSLR", "Photo processing failed", error)
                    dispatch("onError", JSONObject()
                        .put("message", error.message ?: "Photo processing failed. Please try again.")
                        .toString())
                } finally {
                    dispatch("onBusy", JSONObject().put("busy", false).toString())
                }
            }
        }

        @JavascriptInterface fun applyIntelligenceColor(mode: String) {
            val normalized = mode.trim().lowercase()
            if (normalized !in setOf("natural", "vivid", "vibrant", "monochrome")) {
                dispatch("onError", JSONObject().put("message", "Unknown Intelligence Color mode.").toString())
                return
            }
            val requestId = synchronized(this@MainActivity) { ++intelligenceColorRequestId }
            photoScope.launch {
                val base = presetBaseBitmap
                if (base == null || base.isRecycled) return@launch
                try {
                    val result = withContext(Dispatchers.Default) { IntelligenceColor.apply(base, normalized) }
                    if (requestId != synchronized(this@MainActivity) { intelligenceColorRequestId }) {
                        result.recycle()
                        return@launch
                    }
                    editedBitmap?.takeIf { it !== base && !it.isRecycled }?.recycle()
                    editedBitmap = result
                    editedIntelligenceColorMode = normalized
                    val url = withContext(Dispatchers.IO) { bitmapDataUrl(result, 2048, 90) }
                    dispatch("onIntelligenceColorApplied", JSONObject().put("dataUrl", url)
                        .put("mode", normalized.replaceFirstChar { it.uppercase() }).toString())
                    logDebug("INTELLIGENCE_COLOR", "Applied $normalized from the unchanged preset result")
                } catch (error: Exception) {
                    logDebug("INTELLIGENCE_COLOR_ERROR", error.message ?: "Unknown error")
                    dispatch("onError", JSONObject().put("message", error.message ?: "Could not apply Intelligence Color.").toString())
                } finally {
                    dispatch("onBusy", JSONObject().put("busy", false).toString())
                }
            }
        }

        @JavascriptInterface fun analyzeRelight() {
            val source = originalBitmap
            if (source == null || source.isRecycled) {
                dispatch("onRelightAnalysisError", JSONObject().put("message", "Choose a photo before analysis.").toString())
                return
            }
            photoScope.launch {
                try {
                    logDebug("RELIGHT_ANALYSIS", "Starting explicit subject and spatial-light analysis for ${source.width}x${source.height}")
                    // Re-run segmentation on demand. The cache is swapped only after
                    // the replacement scene profile is ready.
                    withContext(Dispatchers.Default) { SubjectRelight.prepare(source, applicationContext, forceReanalyze = true) }
                    if (source !== originalBitmap || source.isRecycled) {
                        logDebug("RELIGHT_ANALYSIS", "Discarded analysis because the selected photo changed")
                        dispatch("onRelightAnalysisError", JSONObject().put("message", "The photo changed. Analyze the current photo again.").toString())
                    } else {
                        val overlay = withContext(Dispatchers.Default) { SubjectRelight.createGuidanceOverlay(source) }
                        val overlayUrl = try {
                            if (overlay != null) withContext(Dispatchers.IO) { bitmapDataUrl(overlay, 1024, 88) } else ""
                        } finally {
                            overlay?.takeIf { !it.isRecycled }?.recycle()
                        }
                        logDebug("RELIGHT_ANALYSIS", "Analysis ready; subjectMask=" + overlayUrl.isNotEmpty())
                        dispatch("onRelightAnalyzed", JSONObject()
                            .put("width", source.width)
                            .put("height", source.height)
                            .put("maskOverlay", overlayUrl)
                            .put("hasSubjectMask", overlayUrl.isNotEmpty())
                            .toString())
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logDebug("RELIGHT_ANALYSIS_ERROR", "${error.javaClass.simpleName}: ${error.message}")
                    dispatch("onRelightAnalysisError", JSONObject()
                        .put("message", error.message ?: "Photo analysis failed. Please try again.")
                        .toString())
                }
            }
        }

        @JavascriptInterface fun autoRelight(mode: String = "realistic") {
            val generation = relightGeneration.get()
            val source = originalBitmap
            if (source == null || source.isRecycled) {
                dispatch("onError", JSONObject().put("message", "Choose a photo before using Auto Relight.").toString())
                return
            }
            photoScope.launch {
                dispatch("onBusy", JSONObject().put("busy", true).toString())
                try {
                    logDebug("RELIGHT_AUTO", "Starting adaptive Harsh Flash render")
                    val isHarshFlash = mode.equals("harshflash", ignoreCase = true) || mode.equals("strong", ignoreCase = true)
                    val isDirectFlash = isHarshFlash
                    val result = withContext(Dispatchers.Default) {
                        SubjectRelight.prepare(source, applicationContext, forceReanalyze = true, includeDepth = isHarshFlash)
                        val settings = SubjectRelight.autoSettings(source)
                        // Each mode is a complete lighting recipe: intensity and
                        // advanced light shaping are tuned together.
                        // Harsh Flash uses adaptive subject-aware illumination with restrained ambient preservation.
                        val profile = when {
                            mode.equals("soft", ignoreCase = true) -> Triple(0.42f, 0.94f, 0.22f) to 0.30f
                            else -> Triple(0.56f, 0.88f, 0.30f) to 0.32f
                        }
                        val tunedStrength = if (isHarshFlash) settings.strength.coerceIn(0.24f, 0.78f)
                            else (settings.strength * profile.first.first).coerceIn(0f, 0.42f)
                        val tunedSoftness = if (isHarshFlash) settings.softness else
                            (settings.softness * 0.58f + profile.first.second * 0.42f).coerceIn(0.58f, 0.96f)
                        val tunedFalloff = if (isHarshFlash) settings.falloff else
                            (settings.falloff * 0.58f + profile.first.third * 0.42f).coerceIn(0.12f, 0.82f)
                        val tunedAmbient = if (isHarshFlash) settings.ambientBalance else
                            (settings.ambientBalance * 0.58f + profile.second * 0.42f).coerceIn(0.18f, 0.62f)
                        val shouldRender = settings.shouldApply || isHarshFlash
                        val backgroundDim = if (isHarshFlash) 0f else 0.065f
                        val bitmap = if (shouldRender) {
                            SubjectRelight.apply(applicationContext, source, source, tunedStrength, null,
                                settings.lightX, settings.lightY, tunedSoftness, tunedFalloff,
                                tunedAmbient, backgroundDim, isDirectFlash)
                                ?: throw IllegalStateException("Harsh Flash could not render this photo.")
                        } else {
                            source.copy(Bitmap.Config.ARGB_8888, false)
                                ?: throw IllegalStateException("Could not preserve the original photo.")
                        }
                        lastRelightRequest = RelightRequest(tunedStrength, false, settings.lightX, settings.lightY, tunedSoftness, tunedFalloff, tunedAmbient, backgroundDim, isDirectFlash)
                        Triple(bitmap, if (shouldRender) tunedStrength else 0f, shouldRender)
                    }
                    if (source !== originalBitmap || source.isRecycled ||
                        generation != relightGeneration.get()
                    ) {
                        if (!result.first.isRecycled) result.first.recycle()
                        throw CancellationException("Relight result was superseded.")
                    }
                    relightBitmap?.takeIf { it !== source && it !== result.first && !it.isRecycled }?.recycle()
                    relightBitmap = result.first
                    val preview = withContext(Dispatchers.IO) { bitmapDataUrl(result.first, 2048, 92) }
                    dispatch("onRelightApplied", JSONObject().put("dataUrl", preview)
                        .put("look", if (isHarshFlash) "Harsh Flash" else "AI Auto Relight")
                        .put("strength", result.second).put("changed", result.third)
                        .put("width", result.first.width).put("height", result.first.height).toString())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                    logDebug("RELIGHT_AUTO", "Harsh Flash completed; strength=" + result.second)
                } catch (error: Exception) {
                    logDebug("RELIGHT_AUTO_ERROR", error.javaClass.simpleName + ": " + error.message)
                    dispatch("onError", JSONObject().put("message", error.message ?: "AI Relight failed.").toString())
                } finally {
                    dispatch("onBusy", JSONObject().put("busy", false).toString())
                }
            }
        }

        @JavascriptInterface fun relightPhoto(strength: Float, previewOnly: Boolean, lightX: Float, lightY: Float, softness: Float, falloff: Float, ambient: Float) {
            synchronized(relightRequestLock) {
                // Coalesce slider and light-position changes into one latest frame.
                pendingRelightRequest = RelightRequest(strength.coerceIn(0f, 1f), previewOnly, lightX.coerceIn(0.05f, 0.95f), lightY.coerceIn(0.07f, 0.93f), softness.coerceIn(0f, 1f), falloff.coerceIn(0f, 1f), ambient.coerceIn(0f, 1f))
                if (!previewOnly) lastRelightRequest = pendingRelightRequest
                if (relightJob?.isActive == true) return
                relightJob = photoScope.launch { drainRelightRequests() }
            }
        }

        private suspend fun drainRelightRequests() {
            while (true) {
                val request = synchronized(relightRequestLock) {
                    val next = pendingRelightRequest
                    pendingRelightRequest = null
                    if (next == null) relightJob = null
                    next
                } ?: return
                val generation = relightGeneration.get()
                val strength = request.strength
                val previewOnly = request.previewOnly
                val source = originalBitmap
                if (source == null) {
                    logDebug("RELIGHT", "Rejected: no original photo is loaded")
                    dispatch("onError", JSONObject().put("message", "Choose a photo first.").toString())
                    continue
                }
                try {
                    val result = withContext(Dispatchers.Default) {
                        // Always render from the original, never from a preset or prior preview.
                        SubjectRelight.apply(applicationContext, source, source, strength, if (previewOnly) 640 else null, request.lightX, request.lightY, request.softness, request.falloff, request.ambient, request.backgroundDim, request.directFlash)
                    }
                    if (result != null) {
                        // A clear action invalidates this generation even if native work
                        // could not observe coroutine cancellation while rendering.
                        if (generation != relightGeneration.get()) {
                            if (!result.isRecycled) result.recycle()
                            continue
                        }
                        // Drop obsolete renders before JPEG encoding when the slider has moved on.
                        val superseded = previewOnly && synchronized(relightRequestLock) { pendingRelightRequest != null }
                        if (superseded) {
                            result.recycle()
                            logDebug("RELIGHT_FRAME_DROP", "Discarded stale render at strength=$strength")
                            continue
                        }
                        val preview = withContext(Dispatchers.IO) {
                            bitmapDataUrl(result, if (previewOnly) 480 else 2048, if (previewOnly) 62 else 90)
                        }
                        if (previewOnly) {
                            val delivered = synchronized(relightRequestLock) {
                                if (pendingRelightRequest == null) {
                                    dispatch("onRelightPreview", JSONObject().put("dataUrl", preview).put("strength", strength).toString())
                                    true
                                } else false
                            }
                            if (delivered) logDebug("RELIGHT_PREVIEW", "Delivered frame at strength=$strength; size=${result.width}x${result.height}")
                            else logDebug("RELIGHT_FRAME_DROP", "Discarded stale encoded frame at strength=$strength")
                            result.recycle()
                        } else {
                            if (generation != relightGeneration.get()) {
                                if (!result.isRecycled) result.recycle()
                                continue
                            }
                            relightBitmap?.takeIf { it !== source && it !== result && !it.isRecycled }?.recycle()
                            relightBitmap = result
                            dispatch("onRelightApplied", JSONObject().put("dataUrl", preview).put("look", "Dynamic Relight").put("width", result.width).put("height", result.height).toString())
                            logDebug("RELIGHT", "Full-resolution relight committed at strength=$strength")
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logDebug("RELIGHT_ERROR", "${error.javaClass.simpleName}: ${error.message}")
                    dispatch("onError", JSONObject().put("message", error.message ?: "Relight could not be applied.").toString())
                }
            }
        }

        @JavascriptInterface fun savePhoto(target: String = "edit", upscaleTo16Mp: Boolean = false, hdEnchantmentEnabled: Boolean = false) {
            photoScope.launch {
                val uri = originalPhotoUri
                val previewBitmap = if (target == "relight") relightBitmap ?: originalBitmap else editedBitmap ?: originalBitmap
                if (previewBitmap == null) {
                    dispatch("onError", JSONObject().put("message", "Nothing to save yet.").toString())
                    return@launch
                }
                dispatch("onBusy", JSONObject().put("busy", true).toString())
                var exportBitmap: Bitmap? = null
                try {
                    exportBitmap = if (uri != null) {
                        dispatch("onProgress", JSONObject().put("progress", 0.08).put("detail", "Loading original photo").toString())
                        val fullSource = withContext(Dispatchers.IO) { decodePhoto(uri, fullResolution = true) }
                            ?: throw IllegalStateException("The original photo could not be decoded.")
                        var keepFullSource = false
                        try {
                            val rendered = when {
                                target == "relight" -> {
                                    val request = lastRelightRequest
                                        ?: throw IllegalStateException("Apply Relight again before exporting its full-resolution result.")
                                    dispatch("onProgress", JSONObject().put("progress", 0.28).put("detail", "Rebuilding subject lighting").toString())
                                    withContext(Dispatchers.Default) {
                                        SubjectRelight.apply(applicationContext, fullSource, fullSource, request.strength, null,
                                            request.lightX, request.lightY, request.softness, request.falloff, request.ambient, request.backgroundDim, request.directFlash, )
                                    } ?: throw IllegalStateException("Full-resolution Relight could not be rendered.")
                                }
                                editedBitmap != null -> {
                                    dispatch("onProgress", JSONObject().put("progress", 0.35).put("detail", "Rendering full-resolution edit").toString())
                                    withContext(Dispatchers.Default) {
                                        val base = LocalPhotoEditor.edit(fullSource, editedLookName, autoMode = false).bitmap
                                        val colorMode = editedIntelligenceColorMode
                                        if (colorMode == null) base else {
                                            try {
                                                IntelligenceColor.apply(base, colorMode).also { output ->
                                                    if (output !== base && !base.isRecycled) base.recycle()
                                                }
                                            } catch (error: Exception) {
                                                if (!base.isRecycled) base.recycle()
                                                throw error
                                            }
                                        }
                                    }
                                }
                                else -> fullSource
                            }
                            if (rendered === fullSource) keepFullSource = true
                            rendered
                        } finally {
                            if (!keepFullSource && !fullSource.isRecycled) fullSource.recycle()
                        }
                    } else previewBitmap

                    val renderedBitmap = exportBitmap
                        ?: throw IllegalStateException("The export renderer returned no image.")
                    val renderedPixels = renderedBitmap.width.toLong() * renderedBitmap.height.toLong()
                    if (upscaleTo16Mp && renderedPixels < 16_000_000L) {
                        dispatch("onProgress", JSONObject().put("progress", 0.72).put("detail", "Upscaling export to 16MP").toString())
                        val upscaled = withContext(Dispatchers.Default) {
                            ExportUpscaler.upscaleTo16Mp(renderedBitmap) { fraction ->
                                runOnUiThread {
                                    dispatch("onProgress", JSONObject()
                                        .put("progress", 0.72 + fraction * 0.16)
                                        .put("detail", "High-quality 16MP interpolation")
                                        .toString())
                                }
                            }
                        }
                        if (upscaled !== renderedBitmap) {
                            if (!renderedBitmap.isRecycled) renderedBitmap.recycle()
                            exportBitmap = upscaled
                        }
                    } else {
                        logDebug("EXPORT", if (upscaleTo16Mp) "Source is already at or above 16MP; keeping native resolution" else "Keeping native source resolution; 16MP upscale is disabled")
                    }
                    val finalBitmap = exportBitmap ?: renderedBitmap
                    val finalWidth = finalBitmap.width
                    val finalHeight = finalBitmap.height
                    if (hdEnchantmentEnabled) {
                        dispatch("onProgress", JSONObject().put("progress", 0.88).put("detail", "Finishing optional HD detail").toString())
                        withContext(Dispatchers.Default) {
                            ExportDetailEnhancer.enhanceInPlace(finalBitmap) { fraction ->
                                runOnUiThread {
                                    dispatch("onProgress", JSONObject()
                                        .put("progress", 0.88 + fraction * 0.035)
                                        .put("detail", "Adaptive HD detail enhancement")
                                        .toString())
                                }
                            }
                        }
                    }
                    logDebug("SAVE", "Saving ${finalWidth}x${finalHeight} JPEG; target=$target; 16MP=$upscaleTo16Mp; HD Enchantment=$hdEnchantmentEnabled")
                    dispatch("onProgress", JSONObject().put("progress", 0.94).put("detail", "Writing maximum-resolution JPEG").toString())
                    val saved = withContext(Dispatchers.IO) { saveBitmap(finalBitmap) }
                    logDebug("SAVE", if (saved) "Save succeeded" else "Save failed")
                    dispatch(if (saved) "onSaved" else "onError",
                        if (saved) "{}" else JSONObject().put("message", "Could not save the photo.").toString())
                } catch (error: OutOfMemoryError) {
                    logDebug("SAVE_ERROR", "Out of memory during full-resolution export")
                    dispatch("onError", JSONObject().put("message", "This original is too large to render safely in available memory. The source file was not changed.").toString())
                } catch (error: Exception) {
                    logDebug("SAVE_ERROR", "${error.javaClass.simpleName}: ${error.message}")
                    dispatch("onError", JSONObject().put("message", error.message ?: "Could not export the original-resolution photo.").toString())
                } finally {
                    exportBitmap?.takeIf { it !== previewBitmap && !it.isRecycled }?.recycle()
                    dispatch("onBusy", JSONObject().put("busy", false).toString())
                }
            }
        }

        @JavascriptInterface fun getExportInfo(target: String = "edit") {
            photoScope.launch {
                val bitmap = if (target == "relight") relightBitmap ?: originalBitmap
                    else editedBitmap ?: originalBitmap
                if (bitmap == null || bitmap.isRecycled) return@launch
                try {
                    val sizeBytes = withContext(Dispatchers.IO) {
                        val stream = ByteArrayOutputStream()
                        stream.use {
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)
                            it.size().toLong()
                        }
                    }
                    val preset = when {
                        target == "relight" && relightBitmap != null ->
                            if (lastRelightRequest?.directFlash == true) "Harsh Flash" else "AI Auto Relight"
                        target != "relight" && editedBitmap != null -> editedLookName
                        else -> "Original"
                    }
                    val exportWidth = originalSourceWidth.takeIf { it > 0 } ?: bitmap.width
                    val exportHeight = originalSourceHeight.takeIf { it > 0 } ?: bitmap.height
                    dispatch("onExportInfo", JSONObject()
                        .put("lookName", preset)
                        .put("fileType", "JPEG")
                        .put("width", exportWidth)
                        .put("height", exportHeight)
                        .put("megapixels", exportWidth.toDouble() * exportHeight.toDouble() / 1_000_000.0)
                        .put("sizeBytes", sizeBytes)
                        .toString())
                } catch (error: Exception) {
                    logDebug("EXPORT_INFO_ERROR", "${error.javaClass.simpleName}: ${error.message}")
                    dispatch("onError", JSONObject().put("message", "Couldn't calculate export details.").toString())
                }
            }
        }

        @JavascriptInterface fun haptic() {
            runOnUiThread {
                val target = webView ?: window.decorView
                // Android routes this through the device's configured touch-feedback
                // system, so intensity and the user's haptic setting are respected.
                val performed = target.performHapticFeedback(
                    android.view.HapticFeedbackConstants.VIRTUAL_KEY
                )
                logDebug("HAPTIC", if (performed) "Touch feedback performed" else "Touch feedback unavailable or disabled")
            }
        }
    }

    private fun initializeDebugLogStorage() {
        try {
            val directory = File(filesDir, "debug")
            if (!directory.exists() && !directory.mkdirs()) {
                android.util.Log.e("OTDSLR-Debug", "Could not create internal debug directory")
                return
            }
            val file = File(directory, "otdslr-debug.log")
            if (file.exists() && file.length() > 1_000_000L) {
                val previous = File(directory, "otdslr-debug.previous.log")
                if (previous.exists()) previous.delete()
                if (!file.renameTo(previous)) file.writeText("")
            }
            debugLogFile = file
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publicDebugLogUri = findOrCreatePublicDebugLog()
            }
            logDebug("DEBUG_STORAGE", "Persistent log initialized: app-private backup plus Downloads/OTDSLR/otdslr-debug.log")
        } catch (error: Exception) {
            android.util.Log.e("OTDSLR-Debug", "Debug storage initialization failed", error)
        }
    }

    private fun findOrCreatePublicDebugLog(): Uri? {
        return try {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Downloads._ID)
            val selection = "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?"
            val args = arrayOf("otdslr-debug.log", "Download/OTDSLR/")
            val existing = contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
                if (cursor.moveToFirst()) Uri.withAppendedPath(collection, cursor.getLong(0).toString()) else null
            }
            existing ?: run {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "otdslr-debug.log")
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/OTDSLR/")
                }
                contentResolver.insert(collection, values)
            }
        } catch (error: Exception) {
            android.util.Log.e("OTDSLR-Debug", "Could not create visible Downloads log", error)
            null
        }
    }

    private fun logDebug(level: String, message: String) {
        val safeMessage = message.replace(Regex("data:image/[^;]+;base64,[A-Za-z0-9+/=]+"), "[image-data-redacted]")
        val line = "${java.time.Instant.now()} [$level] $safeMessage"
        synchronized(debugLock) {
            debugLines.add(line)
            while (debugLines.size > 600) debugLines.removeAt(0)
            try {
                debugLogFile?.let { file ->
                    FileOutputStream(file, true).use { stream ->
                        stream.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                        stream.flush()
                    }
                }
                publicDebugLogUri?.let { uri ->
                    contentResolver.openOutputStream(uri, "wa")?.use { stream ->
                        stream.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                        stream.flush()
                    }
                }
            } catch (error: Exception) {
                android.util.Log.e("OTDSLR-Debug", "Could not persist debug line", error)
            }
        }
        android.util.Log.println(
            if (level.contains("ERROR") || level.endsWith("_ERROR") || level == "FATAL") android.util.Log.ERROR else android.util.Log.INFO,
            "OTDSLR-Debug",
            line
        )
    }

    private fun buildDebugLog(): String = synchronized(debugLock) {
        val persisted = try {
            debugLogFile?.takeIf { it.exists() }?.readText(StandardCharsets.UTF_8)
        } catch (error: Exception) {
            "Unable to read persistent log: ${error.javaClass.simpleName}: ${error.message}\n"
        }
        val previous = debugLogFile?.parentFile?.let { File(it, "otdslr-debug.previous.log") }
        "OTDSLR DEBUG LOG\nDevice: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nStorage: Downloads/OTDSLR/otdslr-debug.log (plus app-private backup)\n\n" +
            (if (previous?.exists() == true) "----- PREVIOUS LOG (ROTATED) -----\n${previous.readText(StandardCharsets.UTF_8)}\n" else "") +
            (persisted ?: debugLines.joinToString("\n"))
    }

    private fun copyDebugLogToClipboard() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("OTDSLR Debug Log", buildDebugLog()))
        logDebug("DEBUG", "Log copied to clipboard")
    }

    private fun dispatch(name: String, json: String) {
        logDebug("BRIDGE_EVENT", "Dispatch $name")
        val safe = JSONObject.quote(json)
        runOnUiThread {
            webView?.evaluateJavascript("window.otdslr && window.otdslr.$name && window.otdslr.$name(JSON.parse($safe));", null)
        }
    }

    private fun readPhotoDimensions(uri: Uri): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 0 to 0

        val orientation = contentResolver.openInputStream(uri)?.use {
            androidx.exifinterface.media.ExifInterface(it).getAttributeInt(
                androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
            )
        } ?: androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL

        // EXIF orientations 5–8 rotate the displayed image into portrait/landscape.
        return if (orientation in 5..8) bounds.outHeight to bounds.outWidth
        else bounds.outWidth to bounds.outHeight
    }

    private suspend fun decodePhoto(uri: Uri, fullResolution: Boolean = false): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            var sample = 1
            if (!fullResolution) {
                while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048 ||
                    (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 4_200_000L) sample *= 2
            } else {
                val megapixels = bounds.outWidth.toLong() * bounds.outHeight.toLong() / 1_000_000L
                logDebug("EXPORT_DECODE", "Original source ${bounds.outWidth}x${bounds.outHeight} (${megapixels}MP); decoding full resolution")
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return@withContext null
            val orientation = contentResolver.openInputStream(uri)?.use {
                androidx.exifinterface.media.ExifInterface(it).getAttributeInt(
                    androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
                )
            } ?: androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
            val matrix = Matrix()
            when (orientation) {
                2 -> matrix.preScale(-1f, 1f)
                3 -> matrix.postRotate(180f)
                4 -> matrix.preScale(1f, -1f)
                // Mirrored + rotated EXIF cases are common on front-camera photos.
                5 -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                6 -> matrix.postRotate(90f)
                7 -> {
                    matrix.setRotate(270f)
                    matrix.postScale(-1f, 1f)
                }
                8 -> matrix.postRotate(270f)
            }
            if (matrix.isIdentity) decoded else {
                val fixed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (fixed !== decoded) decoded.recycle()
                fixed
            }
        } catch (error: Exception) {
            logDebug("PHOTO_DECODE_ERROR", "${error.javaClass.simpleName}: ${error.message}")
            null
        }
    }

    private fun bitmapDataUrl(source: Bitmap, maxSide: Int, quality: Int): String {
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val preview = if (scale < 1f) Bitmap.createScaledBitmap(
            source, (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1), true
        ) else source
        val bytes = try {
            ByteArrayOutputStream().use {
                preview.compress(Bitmap.CompressFormat.JPEG, quality, it)
                it.toByteArray()
            }
        } finally {
            if (preview !== source && !preview.isRecycled) preview.recycle()
        }
        return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun saveBitmap(bitmap: Bitmap): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "OTDSLR_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/OTDSLR")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            val written = contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) } ?: false
            if (!written) {
                contentResolver.delete(uri, null, null)
                false
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    contentResolver.update(uri, ready, null, null)
                }
                true
            }
        } catch (error: Exception) {
            logDebug("SAVE_ERROR", "${error.javaClass.simpleName}: ${error.message}")
            contentResolver.delete(uri, null, null)
            false
        }
    }
}
