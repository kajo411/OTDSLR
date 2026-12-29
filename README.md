# OTDSLR

One-tap cloud-AI photo editing for Android.

## Product
- Native Android app built with Kotlin and Jetpack Compose.
- Flow: choose a photo → choose a camera look → tap DSLR AUTO → compare → save.
- Shared master editing prompt with AUTO, Sony-, Canon-, Leica-, and Fujifilm-inspired color direction.
- Original image remains separate from the generated result.

## Cloud AI architecture
- Android sends a compressed JPEG and the selected camera-aware prompt to the OTDSLR Vercel API at `/api/edit`.
- The server calls Google's Gemini image-editing model `gemini-3.1-flash-image`.
- The API key and access token are server environment variables, never stored in source code.
- Cloud output is normalized to JPEG and returned to the app. The requested model output size is 2K.
- The upload is resized/compressed to fit serverless request limits; very large originals may lose some input detail.
- AI may still alter small details despite strict preservation instructions. Always review the result before saving.

## Required configuration
Before cloud editing can run, configure:
- Vercel environment variables: `GEMINI_API_KEY` and `OTDSLR_ACCESS_TOKEN`.
- GitHub Actions repository secrets: `OTDSLR_API_BASE_URL` (deployed HTTPS URL ending in `/api/edit`) and `OTDSLR_ACCESS_TOKEN` (same value as the Vercel token).

Use a unique random access token. Do not commit or paste API keys or tokens into source files or chat. The server rejects requests without both secrets and a matching bearer token. The endpoint accepts POST only, validates request sizes, and disables response caching.

## Build
Open the project in Android Studio with JDK 17 and allow Gradle sync. GitHub Actions builds a debug APK with Gradle 8.11.1. The app targets Android SDK 35 and supports Android 8.0 (API 26) and newer.

## Privacy
Selected photos are uploaded over HTTPS to the configured OTDSLR backend and forwarded to Google's Gemini image model. Do not upload sensitive images. The OTDSLR API does not intentionally persist the uploaded photo; provider processing is subject to Google's API terms and retention policies.

## License
MIT
