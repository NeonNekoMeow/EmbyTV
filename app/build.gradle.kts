import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.neko.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.neko.tv"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // Real dependency versions exposed to the About page / license sheet (no UI hardcoding).
        buildConfigField("String", "COMPOSE_BOM_VERSION", "\"${libs.versions.composeBom.get()}\"")
        buildConfigField("String", "MEDIA3_VERSION", "\"${libs.versions.media3.get()}\"")
        buildConfigField(
            "String",
            "JELLYFIN_MEDIA3_FFMPEG_VERSION",
            "\"${libs.versions.jellyfinMedia3.get()}\"",
        )
        buildConfigField("String", "MPV_LIB_VERSION", "\"${libs.versions.mpvLib.get()}\"")
        buildConfigField("String", "COIL_VERSION", "\"${libs.versions.coil.get()}\"")
        buildConfigField("String", "OKHTTP_VERSION", "\"${libs.versions.okhttp.get()}\"")
        buildConfigField("String", "RETROFIT_VERSION", "\"${libs.versions.retrofit.get()}\"")
        buildConfigField("String", "HILT_VERSION", "\"${libs.versions.hilt.get()}\"")
        buildConfigField(
            "String",
            "KOTLINX_SERIALIZATION_VERSION",
            "\"${libs.versions.kotlinxSerializationJson.get()}\"",
        )
        buildConfigField("String", "DATASTORE_VERSION", "\"${libs.versions.datastore.get()}\"")

        // TMDB API key is never hardcoded or committed. Configure via a Gradle property /
        // environment variable (TMDB_API_KEY) or the runtime DataStore override; blank means
        // TMDB metadata is silently skipped and the detail page falls back to Emby fields.
        val tmdbApiKey = ((project.findProperty("TMDB_API_KEY") as String?)
            ?: System.getenv("TMDB_API_KEY")
            ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "TMDB_API_KEY", "\"$tmdbApiKey\"")
        val mdblistApiKey = ((project.findProperty("MDBLIST_API_KEY") as String?)
            ?: System.getenv("MDBLIST_API_KEY")
            ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "MDBLIST_API_KEY", "\"$mdblistApiKey\"")
        val opensubtitlesApiKey = ((project.findProperty("OPENSUBTITLES_API_KEY") as String?)
            ?: System.getenv("OPENSUBTITLES_API_KEY")
            ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "OPENSUBTITLES_API_KEY", "\"$opensubtitlesApiKey\"")
        // YouTube Data API v3 key used by the detail-page trailer search. Blank disables the
        // runtime DataStore fallback and trailer search reports "not configured" with zero network.
        val youtubeApiKey = ((project.findProperty("YOUTUBE_API_KEY") as String?)
            ?: System.getenv("YOUTUBE_API_KEY")
            ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "YOUTUBE_API_KEY", "\"$youtubeApiKey\"")

        // Trakt OAuth application credentials (client id/secret). Never hardcoded or committed;
        // configure via Gradle property / environment variable (TRAKT_CLIENT_ID / TRAKT_CLIENT_SECRET).
        // Blank means Trakt stays unconfigured and no Trakt request is ever made.
        val traktClientId = ((project.findProperty("TRAKT_CLIENT_ID") as String?)
            ?: System.getenv("TRAKT_CLIENT_ID")
            ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "TRAKT_CLIENT_ID", "\"$traktClientId\"")
        val traktClientSecret = ((project.findProperty("TRAKT_CLIENT_SECRET") as String?)
            ?: System.getenv("TRAKT_CLIENT_SECRET")
            ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "TRAKT_CLIENT_SECRET", "\"$traktClientSecret\"")

        // Diagnostic log upload endpoint (tmdbneko Worker /log-upload). Blank hides the feature.
        val logUploadUrl = ((project.findProperty("LOG_UPLOAD_URL") as String?)
            ?: System.getenv("LOG_UPLOAD_URL")
            ?: "https://tmdbneko.dpdns.org/log-upload")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "LOG_UPLOAD_URL", "\"${logUploadUrl.trim()}\"")
        val logUploadToken = ((project.findProperty("LOG_UPLOAD_TOKEN") as String?)
            ?: System.getenv("LOG_UPLOAD_TOKEN")
            ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "LOG_UPLOAD_TOKEN", "\"${logUploadToken.trim()}\"")

        ndk {
            // TV boxes and Android TV devices are ARM; keep both 64-bit and 32-bit ARM.
            // x86/x86_64 from the libmpv AAR are emulator-only and add ~55 MB to the APK.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Local debug keystore signs release for sideload testing; no production secrets
            // are committed. adb install -r app/build/outputs/apk/release/app-release.apk
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // libmpv bundles libc++_shared.so for every ABI; keep a single copy if another
            // native dependency contributes the same runtime library.
            pickFirsts += listOf("**/libc++_shared.so")
            // AkDanmaku is vendored from source and only uses pure-Java libGDX/Ashley classes;
            // exclude the legacy 4KB-aligned libgdx.so so no unpadded native library can ship.
            excludes += "**/libgdx.so"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Compose for TV. Never mix in androidx.compose.material3 Button/Card.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.tv.material)
    // TvLazyColumn / TvLazyRow for TV D-pad aware lazy rows.
    implementation(libs.androidx.tv.foundation)

    // Navigation + Hilt
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Persistence
    implementation(libs.androidx.datastore.preferences)

    // Networking + serialization
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Images: coil-network-okhttp reuses the Hilt-provided OkHttpClient.
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Media3: dependencies are wired now; playback logic lands in a later stage.
    // Media3 1.8.0 pulls the obsolete org.jetbrains.kotlin:kotlin-bom:1.8.0 platform, which
    // conflicts with the app's Kotlin 2.2.21 stdlib and triggers a Gradle 8.14.9 resolution
    // result serialization bug ("Corrupt serialized resolution result"). Excluding only that
    // BOM keeps Media3's real dependencies while letting the Kotlin plugin manage stdlib.
    implementation(libs.androidx.media3.exoplayer) {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-bom")
    }
    implementation(libs.androidx.media3.exoplayer.hls) {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-bom")
    }
    implementation(libs.androidx.media3.datasource.okhttp) {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-bom")
    }
    implementation(libs.androidx.media3.ui) {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-bom")
    }
    // Jellyfin's Media3 FFmpeg extension: software audio decoders (AC3/EAC3/DTS/TrueHD/FLAC/
    // ALAC/AAC/MP3/PCM) as a fallback when MediaCodec has no usable decoder. Audio-only; video
    // stays on MediaCodec. Same kotlin-bom exclusion as the other Media3 1.8.0 artifacts.
    implementation(libs.jellyfin.media3.ffmpeg.decoder) {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-bom")
    }
    implementation(libs.mpv.lib)

    // Forked AkDanmaku danmaku engine: pure-Java libGDX/Ashley classes only (no native libgdx.so).
    implementation(libs.gdx.core)
    implementation(libs.ashley)

    // Unit tests. MockWebServer + coroutines-test are ready for request-count / TTL guards.
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
