package com.kajo.otdslr

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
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
        val nanoStatus = runCatching {
            Generation.getClient().checkStatus().toString().substringAfterLast('.')
        }.getOrElse { error ->
            "CHECK_FAILED: ${error.message ?: error.javaClass.simpleName}"
        }

        val nanoDetail = when {
            nanoStatus == "AVAILABLE" ->
                "Gemini Nano is available through ML Kit on this device. This model understands images and generates text; it does not directly render an edited photo."
            nanoStatus == "DOWNLOADABLE" ->
                "The model can be downloaded for on-device use. No model download was started by this diagnostic."
            nanoStatus == "DOWNLOADING" ->
                "The model is currently being provisioned by Android AICore."
            nanoStatus == "UNAVAILABLE" ->
                "AICore reports that Gemini Nano is unavailable. Device support, AICore setup, OS configuration, or bootloader state may affect availability."
            else ->
                "The ML Kit status check did not complete: $nanoStatus. Check AICore updates and device configuration."
        }

        val cameraDetails = inspectCameras(context)
        val vulkan = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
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
                nanoStatus,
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
                if (vulkan) "FEATURE_REPORTED" else "NOT_REPORTED",
                "Vulkan presence is only a hardware capability hint. Actual GPU acceleration must be tested with the selected ML runtime and model."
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
