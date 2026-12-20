plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "io.github.redfoxius.mobilememo"
    compileSdk = 36
    // Pinned for reproducible builds. (AGP 8.9 needs at least 35; the APK is signed
    // separately in CI with apksigner from build-tools 34, see the workflow.)
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "io.github.redfoxius.mobilememo"
        minSdk = 26
        targetSdk = 36
        // Set by hand for each release (see "Releasing" in the README), so the same commit
        // always builds the same APK. versionCode = major * 10000 + minor * 100 + patch.
        versionCode = 702
        versionName = "0.7.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            // No signingConfig: the release APK is built unsigned and signed afterwards
            // with apksigner, the way F-Droid checks reproducible builds.
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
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

    androidResources {
        // Lists the app's languages for Android 13+ "App languages" settings.
        generateLocaleConfig = true
    }

    packaging {
        jniLibs {
            // Don't strip SQLCipher's .so files: stripping is a known source of
            // non-reproducible APKs.
            keepDebugSymbols += "**/*.so"
        }
    }
}

// The baseline profile (assets/dexopt/baseline.prof) is not always byte-for-byte
// reproducible, so it is not generated. See https://f-droid.org/docs/Reproducible_Builds/
tasks.whenTaskAdded {
    if (name.contains("ArtProfile")) enabled = false
}

// The Room plugin keeps per-variant schema output separate (a plain KSP argument lets
// parallel debug/release tasks clobber the same file) and copies it to schemas/.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.fragment.ktx)
    // Per-app language on Android 8–12 (Android 13+ has it built in).
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.biometric)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.sqlite.ktx)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.exifinterface)
    implementation(libs.kotpass)
    // kotpass exposes okio types (e.g. in Meta) but only declares it as a runtime dependency.
    implementation(libs.okio)

    testImplementation(libs.junit)
    // Android's org.json is a stub in local unit tests.
    testImplementation(libs.org.json)
}
