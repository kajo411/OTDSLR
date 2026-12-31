# OTDSLR

On-device photo editing for Android, built with Kotlin and a hybrid Kotlin/Rust image pipeline.

## Features
- One-tap photo enhancement and camera-inspired looks.
- Local editing, before/after comparison, and full-resolution export.
- ComputeAI analyzes image signals and selects processing settings.
- Adaptive denoising is available as the reliable local fallback.
- Optional NAFNet neural denoising runtime using ONNX Runtime is being integrated.

## AI status
The neural runtime is connected to AI Core, but the NAFNet ONNX model weights are not bundled yet. Until a verified model is installed, OTDSLR uses Adaptive Denoise. Neural processing is not claimed as active until model inference is validated.

Rust currently handles image metrics and pipeline coordination; image-processing stages still run in Kotlin.

## Build
Open in Android Studio with JDK 17 and sync Gradle. GitHub Actions builds the debug APK. The app targets Android SDK 35 and supports Android 8.0 (API 26) and newer.

## Privacy
Local Mode processes photos on-device. Maximum AI Mode can upload a selected photo to the OpenAI Responses API for analysis when the user connects an account. It does not access ChatGPT conversations or memories.

## License
MIT
