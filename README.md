# OTDSLR

One-tap DSLR-style photo enhancement for Android.

## Product direction
- Native Android app built with Kotlin and Jetpack Compose.
- One-tap workflow: choose a photo, apply automatic enhancement, review the result.
- AI enhancement + computational photography architecture.
- Sony, Canon, Leica, and Fujifilm-inspired looks, with DSLR AUTO as the default.

## Current status
Project foundation is being initialized. The first milestone is a working photo-import and local enhancement flow. Advanced AI restoration, depth estimation, realistic portrait bokeh, and camera-brand-inspired color profiles will be added in later milestones.

## Build
Open the project in the latest stable Android Studio, allow Gradle sync, then run the `app` configuration on an Android device (min SDK 26).

## Privacy
Photo processing is intended to happen on-device by default. No account or cloud upload is required for the basic editing flow.

## License
MIT
