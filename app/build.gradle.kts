plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.unicosystem.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.unicosystem.app"
        minSdk = 30
        targetSdk = 34
        versionCode = 23
        versionName = "2.3.0"
        // Only real phones and tablets: keeps MediaPipe's native code to two ABIs.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // Signed with the same key as earlier versions so it installs over them as an update.
            signingConfig = signingConfigs.getByName("debug")
            // Not debuggable: nobody with a USB cable can attach a debugger or read the app's private files.
            isDebuggable = false
            isJniDebuggable = false
            // Not obfuscated: the source is public, so it would add no security and could break the
            // hand-tracking engine's native code.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // Keep the bundled hand model uncompressed so it can be memory-mapped.
    androidResources {
        noCompress += listOf("task", "tflite")
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version")
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Shizuku: privileged (adb-level) access without root. Everything else is plain Android framework.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // QR codes for pairing (show and scan). Pure Java, no Google Play services.
    implementation("com.google.zxing:core:3.5.3")
    // HandSight hand-tracking engine
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("com.google.mediapipe:tasks-vision:1.3.0")
    implementation("androidx.activity:activity:1.8.2")
    implementation("androidx.lifecycle:lifecycle-service:2.6.2")
}
