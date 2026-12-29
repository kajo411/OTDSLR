# OTDSLR

One-tap, on-device photo enhancement for Android.

## Current direction
- Native Android app built with Kotlin and Jetpack Compose.
- Photo selection, camera-look presets, local enhancement, comparison, and gallery saving.
- Original image is kept separate from the edited result.
- Maximum AI Mode can connect to a user's ChatGPT account through the documented open-source Sign in with ChatGPT OAuth/PKCE flow.
- When connected, OTDSLR sends the selected photo to the Responses API for scene analysis, camera-character selection, and a photo-specific edit prompt. The request is not sent to a private ChatGPT conversation.
- The resulting prompt and camera choice guide the current local editor. This build does not generate a replacement image or perform generative image editing.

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
- Xiaomi Camera Engine SDK access requires the developer application/service approval process. Detecting Xiaomi's camera app does not grant SDK access.
- GPU/Vulkan detection is a capability hint, not proof that a specific model is accelerated. NPU support must be verified with a compatible delegate and on-device benchmark.

## Build
Open the project in Android Studio with JDK 17 and allow Gradle sync. GitHub Actions builds a debug APK with Gradle 8.11.1. The app targets Android SDK 35 and supports Android 8.0 (API 26) and newer.

## ChatGPT connection and privacy
- ChatGPT sign-in uses OAuth authorization code + PKCE and validates the returned identity token against OpenAI's published JWKS.
- Access and refresh tokens are encrypted with an Android Keystore AES-GCM key. Tokens are not logged or committed.
- In Maximum AI Mode, the selected photo is uploaded to the OpenAI Responses API for analysis. Requests use `store: false` and streaming, and the app waits for `response.completed`.
- This connection does not read ChatGPT conversations, memories, or the installed ChatGPT app's session.
- ChatGPT plan usage is subject to the user's eligibility, authorization, available model capabilities, and account usage limits.
- Local Mode keeps scene analysis and editing on-device. The Device AI Check reads device capabilities and checks Gemini Nano availability; it does not upload the selected photo or automatically download the model.

## License
MIT
