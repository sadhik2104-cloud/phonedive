import java.util.Properties

plugins { id("com.android.application") }

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localStr(key: String): String =
    (localProps.getProperty(key) ?: "").replace("\\", "\\\\").replace("\"", "\\\"")
val spatialRealTokenUrl = (System.getenv("SPATIALREAL_TOKEN_URL")
    ?: localProps.getProperty("phonedive.spatialreal.token_url") ?: "")
    .replace("\\", "\\\\").replace("\"", "\\\"")
val spatialRealApiBaseUrl = (System.getenv("SPATIALREAL_API_BASE_URL")
    ?: localProps.getProperty("phonedive.spatialreal.api_base_url")
    ?: "https://sadhik-jarvis-spatialreal-token.aethrajarvis.workers.dev")
    .replace("\\", "\\\\").replace("\"", "\\\"")

android {
    buildFeatures { buildConfig = true }
    namespace = "app.phonedive"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.phonedive"
        minSdk = 30
        targetSdk = 36
        versionCode = 90
        versionName = "1.9.67"
        // Phones only. The x86 libraries are for emulators and added more than 110 MB.
        ndk { abiFilters += listOf("arm64-v8a") }
        buildConfigField("String", "SEED_GEMINI_KEY", "\"${localStr("phonedive.gemini.key")}\"")
        buildConfigField("String", "SEED_DEEPSEEK_KEY", "\"${localStr("phonedive.deepseek.key")}\"")
        buildConfigField("String", "SPATIALREAL_TOKEN_URL", "\"$spatialRealTokenUrl\"")
        buildConfigField("String", "SPATIALREAL_API_BASE_URL", "\"$spatialRealApiBaseUrl\"")
    }
    // People download the APK directly, so compress the libraries and the code inside it.
    packaging {
        jniLibs.useLegacyPackaging = true
        dex.useLegacyPackaging = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    val releaseStorePath = System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() && file(it).exists() }
    signingConfigs {
        if (releaseStorePath != null) {
            create("release") {
                storeFile = file(releaseStorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD") ?: ""
            }
        }
    }
    buildTypes {
        release {
            // Never package developer credentials in a distributable build.
            buildConfigField("String", "SEED_GEMINI_KEY", "\"\"")
            buildConfigField("String", "SEED_DEEPSEEK_KEY", "\"\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("ai.spatialreal:android:1.0.0-beta13")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:object-detection:17.0.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    // Optional on-device Qwen3 0.6B INT4 inference (model downloads separately, not bundled in APK).
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.17.1")
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
