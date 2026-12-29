# OTDSLR

One-tap, on-device photo enhancement for Android.

## Current direction
- Native Android app built with Kotlin and Jetpack Compose.
- Photo selection, camera-look presets, local enhancement, comparison, and gallery saving.
- Original image is kept separate from the edited result.
- The Android editor currently uses local image processing; it does not call the cloud image-editing endpoint.

## Device AI diagnostics
The app includes a **Device AI Check** screen that inspects:
- Gemini Nano availability through the official ML Kit GenAI Prompt API and Android AICore.
- AICore package presence (supporting signal only; runtime status is authoritative).
- Camera2 camera count, hardware level, RAW, depth-output, and logical multi-camera capabilities where exposed.
- Vulkan feature reporting.
- Xiaomi camera package presence, clearly separated from actual Xiaomi Camera Engine SDK entitlement.
- LiteRT / MediaPipe and NPU integration candidates.

Gemini Nano can understand multimodal image inputs and produce text on supported devices. It is **not an image-editing or image-generation model**: it cannot directly return a retouched bitmap. OTDSLR will need dedicated on-device vision models and image-processing pipelines for segmentation, depth-aware bokeh, denoising, and detail enhancement.

## Device compatibility notes
- Gemini Nano availability is checked at runtime; merely having an AICore package installed is not sufficient.
- Google documents POCO X8 Pro among supported devices for Gemini Nano 2 direct model access. Actual availability can still depend on RAM, Android/AICore configuration, and model provisioning.
- Google also documents that ML Kit GenAI APIs are not supported on devices with an unlocked bootloader. The app reports runtime status rather than assuming compatibility.
- Xiaomi Camera Engine SDK access requires the developer application/service approval process. Detecting Xiaomi's camera app does not grant SDK access.
- GPU/Vulkan detection is a capability hint, not proof that a specific model is accelerated. NPU support must be verified with a compatible delegate and on-device benchmark.

## Build
Open the project in Android Studio with JDK 17 and allow Gradle sync. GitHub Actions builds a debug APK with Gradle 8.11.1. The app targets Android SDK 35 and supports Android 8.0 (API 26) and newer.

## Privacy
The current Android editor processes the selected photo locally. The Device AI Check reads device capabilities and checks Gemini Nano availability; it does not upload the selected photo or automatically download the model. The repository retains a separate cloud backend, but it is not part of the current editor flow.

## License
MIT
