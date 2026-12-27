import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties
import java.io.FileInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

// FCM needs the Firebase config the user downloads from the console; keep the
// build green until app/google-services.json exists.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
    if (!file("src/debug/google-services.json").exists()) {
        tasks.matching { it.name == "processDebugGoogleServices" || it.name == "processPerformanceGoogleServices" }
            .configureEach { enabled = false }
    }
}

android {
    namespace = "mk.ry.redollars"
    compileSdk = 37

    defaultConfig {
        applicationId = "mk.ry.redollars"
        minSdk = 26
        targetSdk = 36
        versionCode = 31
        versionName = "1.9.1"
    }

    signingConfigs {
        create("release") {
            storeFile = file("../release.keystore")

            val localProperties = Properties()
            val localPropertiesFile = rootProject.file("local.properties")
            if (localPropertiesFile.exists()) {
                localProperties.load(FileInputStream(localPropertiesFile))
            }

            storePassword = System.getenv("RELEASE_STORE_PASSWORD") ?: localProperties.getProperty("RELEASE_STORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: localProperties.getProperty("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: localProperties.getProperty("RELEASE_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-测试版-debug03"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        // Use the release runtime for scroll comparisons while retaining test app data.
        create("performance") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-测试版-debug06"
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    sourceSets.getByName("performance").res.srcDir("src/debug/res")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.0")
    // Document-start JS injection (WebViewCompat.addDocumentStartJavaScript): installs
    // the window.opener shim that captures the rymk-auth JWT postMessage before the
    // auth.ry.mk callback page's own script runs.
    implementation("androidx.webkit:webkit:1.12.1")
    // Backwards-compatible splash: replaces the blank white cold-start window with a
    // branded icon-on-color splash, and uses the platform splash on Android 12+.
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("io.coil-kt.coil3:coil-compose:3.5.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.5.0")
    implementation("io.coil-kt.coil3:coil-gif:3.5.0")

    // ExoPlayer: the platform VideoView/MediaPlayer stack fails on Cloudflare-fronted
    // HTTPS/HTTP-2 video; media3 uses a robust HTTP stack + broad codec support.
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
    // Disk cache (SimpleCache/CacheDataSource) for chat video replays; same version.
    implementation("androidx.media3:media3-datasource:1.8.0")
    implementation("androidx.media3:media3-database:1.8.0")
    implementation("androidx.media3:media3-session:1.8.0")

    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    implementation("com.google.dagger:hilt-android:2.59.2")
    ksp("com.google.dagger:hilt-compiler:2.59.2")
    // Hilt 2.59.2 bundles kotlin-metadata-jvm that reads metadata <= 2.3.0, but AGP 9's
    // built-in Kotlin 2.4.0 emits 2.4.0 metadata. Force the newer reader on the
    // processor classpath until a Hilt release catches up.
    ksp("org.jetbrains.kotlin:kotlin-metadata-jvm:2.4.0")
    implementation("androidx.hilt:hilt-navigation-compose:1.4.0")

    implementation(platform("com.google.firebase:firebase-bom:34.4.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.lifecycle:lifecycle-process:2.11.0")
    implementation("androidx.security:security-crypto:1.0.0")

    testImplementation("junit:junit:4.13.2")
}

// Changing the opt-in must invalidate Gradle's cached test result.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    val live = providers.environmentVariable("LIVE_CERT_TESTS").orElse("false")
    inputs.property("liveCertTests", live)
    outputs.upToDateWhen { live.get() != "true" }
}
