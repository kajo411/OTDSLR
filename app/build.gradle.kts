plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.kajo.otdslr"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kajo.otdslr"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "API_BASE_URL", "\"${providers.gradleProperty("otdslrApiBaseUrl").orNull ?: "https://otdslr-cloud-kadekjonathan-3938.vercel.app/api/edit"}\"")
        buildConfigField("String", "API_ACCESS_TOKEN", "\"${providers.gradleProperty("otdslrAccessToken").orNull ?: ""}\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.03.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.exifinterface:exifinterface:1.4.0")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
