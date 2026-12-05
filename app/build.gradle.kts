plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from environment variables (set by GitHub Actions secrets).
// Without them the release build falls back to the debug key so local builds still work.
val keystorePath: String? = System.getenv("MOA_KEYSTORE_PATH")
val hasReleaseKey = !keystorePath.isNullOrBlank() && file(keystorePath).exists()

android {
    namespace = "com.yuntube.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yuntube.app"
        minSdk = 30 // Android 11+
        targetSdk = 35
        versionCode = (System.getenv("MOA_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("MOA_VERSION_NAME") ?: "0.3.1"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = System.getenv("MOA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MOA_KEY_ALIAS")
                keyPassword = System.getenv("MOA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // yt-dlp wrapper relies on reflection/Jackson; keep R8 off for reliability.
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            // One APK for ordinary (64-bit ARM) phones only.
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    packaging {
        // Python/ffmpeg binaries must be extracted to disk to be executed.
        jniLibs.useLegacyPackaging = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val ytdl = "0.18.1"
    implementation("io.github.junkfood02.youtubedl-android:library:$ytdl")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$ytdl")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
}
