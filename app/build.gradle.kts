plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.sakura.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.sakura.app"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // CI and Release use the same commit timestamp (epoch: 2020-01-01 UTC).
        versionCode = System.getenv("SAKURA_VERSION_CODE")?.toIntOrNull() ?: 1000
        versionName = "0.32.3"
    }
    // Use the external signing key for update compatibility; local builds fall back to debug signing.
    signingConfigs {
        val keystoreFile = System.getenv("SAKURA_KEYSTORE_FILE")
        if (!keystoreFile.isNullOrBlank()) {
            getByName("debug") {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("SAKURA_KEY_PASSWORD")
                keyAlias = System.getenv("SAKURA_KEY_ALIAS") ?: "sakura"
                keyPassword = System.getenv("SAKURA_KEY_PASSWORD")
            }
        }
    }
    // ABI-specific APKs contain only the corresponding QuickJS native libraries.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    // Retain the supported application locales.
    androidResources { localeFilters += listOf("ru", "en") }
    buildTypes {
        // Release uses R8, resource shrinking, and the same configured signing key as Debug.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // Pin the parser revision used by Kotatsu-Redo, rather than a mutable master-SNAPSHOT.
    implementation("com.github.clquwu:kotatsu-parsers-redo:5f2e793e97") {
        exclude(group = "org.json", module = "json")
    }
    // The pinned parsers are compiled against OkHttp 5.1 and Jsoup 1.21.
    implementation("androidx.collection:collection:1.5.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    implementation(project(":plugin-runtime"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")

    implementation("io.insert-koin:koin-androidx-compose:4.1.0")
    implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")
    implementation(platform("com.squareup.okhttp3:okhttp-bom:5.1.0"))
    implementation("com.squareup.okhttp3:okhttp:5.1.0")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
}
