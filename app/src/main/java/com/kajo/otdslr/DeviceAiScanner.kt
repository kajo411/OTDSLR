package com.kajo.otdslr

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation

data class DeviceCapability(
    val title: String,
    val status: String,
    val detail: String
)

data class DeviceScanResult(
    val deviceName: String,
    val androidVersion: String,
    val chipset: String,
    val ramGb: String,
    val capabilities: List<DeviceCapability>
)

object DeviceAiScanner {
    private const val AICORE_PACKAGE = "com.google.android.aicore"
    private const val XIAOMI_CAMERA_PACKAGE = "com.android.camera"

    suspend fun scan(context: Context): DeviceScanResult {
        val pm = context.packageManager
        val aicoreInstalled = isPackageInstalled(pm, AICORE_PACKAGE)
        val xiaomiCameraInstalled = isPackageInstalled(pm, XIAOMI_CAMERA_PACKAGE)
        val ramGb = runCatching {
            val info = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
            "%.1f".format(info.totalMem / (1024.0 * 1024.0 * 1024.0))
        }.getOrDefault("Unknown")

        // This is the authoritative runtime check; package presence alone does not prove
        // that the Gemini Nano model is provisioned and usable for this app.
        val nanoStatusResult = runCatching {
            Generation.getClient().checkStatus()
        }
        val nanoStatus = nanoStatusResult.getOrNull()
        val nanoStatusLabel = when (nanoStatus) {
            FeatureStatus.AVAILABLE -> "AVAILABLE"
            FeatureStatus.DOWNLOADABLE -> "DOWNLOADABLE"
            FeatureStatus.DOWNLOADING -> "DOWNLOADING"
            FeatureStatus.UNAVAILABLE -> "UNAVAILABLE"
            else -> "CHECK_FAILED"
        }
        val nanoDetail = when (nanoStatus) {
            FeatureStatus.AVAILABLE ->
                "Gemini Nano is ready through Android AICore. This Prompt API provides multimodal understanding and text output; it does not directly render an edited photo."
            FeatureStatus.DOWNLOADABLE ->
                "Gemini Nano is supported and can be downloaded on request. This diagnostic does not start a large model download automatically."
            FeatureStatus.DOWNLOADING ->
                "Android AICore is currently preparing the Gemini Nano model."
            FeatureStatus.UNAVAILABLE ->
                "AICore reports that this feature is unavailable right now. Device/model support or AICore configuration may not be ready. OTDSLR does not apply a bootloader check."
            else -> {
                val error = nanoStatusResult.exceptionOrNull()
                "The official ML Kit status API failed: ${error?.message ?: error?.javaClass?.simpleName ?: "unknown error"}. Other local camera and hardware checks continue independently."
            }
        }

        val cameraDetails = inspectCameras(context)
        val systemFeatures = pm.systemAvailableFeatures.associateBy { it.name }
        val vulkanLevel = systemFeatures[PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL]?.version ?: 0
        val vulkanVersion = systemFeatures[PackageManager.FEATURE_VULKAN_HARDWARE_VERSION]?.version ?: 0
        val vulkanCompute = systemFeatures[PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE]?.version ?: 0
        val vulkanReported = vulkanLevel > 0 || vulkanVersion > 0
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { Build.HARDWARE ?: "Unknown" }
        } else {
            Build.HARDWARE ?: "Unknown"
        }

        val capabilities = listOf(
            DeviceCapability(
                "Gemini Nano / Android AICore",
                nanoStatusLabel,
                nanoDetail + if (aicoreInstalled) " AICore package detected." else " AICore package was not detected."
            ),
            DeviceCapability(
                "Xiaomi Camera app",
                if (xiaomiCameraInstalled) "DETECTED" else "NOT_DETECTED",
                if (xiaomiCameraInstalled)
                    "The OEM camera app is present. This does not grant OTDSLR access to Xiaomi's proprietary Camera Engine SDK."
                else
                    "The expected Xiaomi camera package was not found."
            ),
            DeviceCapability(
                "Camera2 hardware",
                if (cameraDetails.isNotEmpty()) "AVAILABLE" else "UNAVAILABLE",
                cameraDetails.ifEmpty { listOf("No Camera2 characteristics could be read.") }.joinToString("\n")
            ),
            DeviceCapability(
                "Vulkan GPU",
                if (vulkanReported) "FEATURE_REPORTED" else "NOT_REPORTED",
                if (vulkanReported) {
                    "Vulkan hardware level $vulkanLevel · API version 0x${vulkanVersion.toString(16)} · compute level $vulkanCompute. These are Android-reported capabilities, not proof that a specific AI model uses the GPU."
                } else {
                    "Android does not report hardware-accelerated Vulkan support through PackageManager on this device."
                }
            ),
            DeviceCapability(
                "LiteRT / MediaPipe",
                "CANDIDATE",
                "The project already includes ML Kit selfie segmentation. LiteRT or MediaPipe depth/segmentation models can be added after model size, license, and device performance are evaluated."
            ),
            DeviceCapability(
                "NPU / neural accelerator",
                "NOT_VERIFIED",
                "Android has no universal public NPU detection flag. A supported inference delegate and real model benchmark are required to verify acceleration."
            ),
            DeviceCapability(
                "Xiaomi Camera Engine SDK",
                "NOT_INTEGRATED",
                "Xiaomi documents an application and service-approval process for third-party Camera Engine access. App presence alone cannot establish SDK entitlement."
            )
        )

        return DeviceScanResult(
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            chipset = soc,
            ramGb = ramGb,
            capabilities = capabilities
        )
    }

    private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean = try {
        pm.getPackageInfo(packageName, 0)
        true
    } catch (_: Exception) {
        false
    }

    private fun inspectCameras(context: Context): List<String> = runCatching {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        manager.cameraIdList.map { id ->
            val chars = manager.getCameraCharacteristics(id)
            val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "Back"
                CameraCharacteristics.LENS_FACING_FRONT -> "Front"
                else -> "External/unknown"
            }
            val level = when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "Legacy"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "Limited"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "Full"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3"
                else -> "Unknown"
            }
            val capabilityIds = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?: intArrayOf()
            val extras = buildList {
                if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in capabilityIds) add("RAW")
                if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT in capabilityIds) add("Depth")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in capabilityIds
                ) add("Multi-camera")
            }
            "Camera $id · $facing · $level" +
                if (extras.isNotEmpty()) " · ${extras.joinToString()}" else ""
        }
    }.getOrDefault(emptyList())
}
