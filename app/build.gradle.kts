plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.localautomator"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.localautomator"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        // Keep APK tiny by targeting modern 64-bit ARM phones only
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    // On-device LLM inference via MediaPipe GenAI
    implementation("com.google.mediapipe:tasks-genai:0.10.35")

    // On-device ONNX Runtime for Chotu-TTS / Paradee TTS models
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.24.3")

    // Folder-scoped file access & Android-compatible audio tagger (MP3, M4A, OGG, Opus)
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.github.Kaned1as:jaudiotagger:2.3.15")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.2")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
