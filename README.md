# OTDSLR

One-tap, on-device photo enhancement for Android.

## Product direction
- Native Android app built with Kotlin and Jetpack Compose.
- Simple workflow: choose a photo → choose a camera look → tap DSLR AUTO.
- Lightweight computational photography first, with optional AI depth and restoration planned.
- Sony-, Canon-, Leica-, and Fujifilm-inspired color looks.

## Implemented in the current foundation
- Android photo picker and bounded image decoding (maximum 4096 px on the long edge).
- Local Canvas/ColorMatrix tone rendering on a background dispatcher (CPU-based in this build).
- Five selectable restrained color looks.
- Redesigned dark studio interface with balanced spacing, centered preview, consistent button sizing, and horizontally scrollable camera looks.
- Original/result comparison toggle.
- Save enhanced JPEGs to the device gallery under `Pictures/OTDSLR`.
- GitHub Actions debug APK build on pushes and pull requests.

## Important limitations
The current enhancement pass is a fast color/tone treatment, **not** a trained AI restoration model. It does not yet perform depth estimation, subject segmentation, realistic optical bokeh, advanced denoising, or detail reconstruction. Those features are planned as separate stages and must be validated against real photos. A processed image cannot be guaranteed to match a real DSLR capture exactly.

## Build
Open the project in Android Studio with JDK 17 and allow Gradle sync. The CI workflow builds a debug APK with Gradle 8.11.1. The app currently targets Android SDK 35 and supports Android 8.0 (API 26) and newer.

## Privacy
The current editing path is on-device. Selected photos are not uploaded to a server.

## License
MIT
