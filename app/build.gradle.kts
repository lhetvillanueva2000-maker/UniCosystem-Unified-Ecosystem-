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
        versionCode = 22
        versionName = "2.2.0"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // Signed with the debug key so the release APK is directly installable.
            signingConfig = signingConfigs.getByName("debug")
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

    // Keep the bundled MediaPipe models / wasm uncompressed so they load fast.
    androidResources {
        noCompress += listOf("tflite", "data", "wasm", "binarypb")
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
}
