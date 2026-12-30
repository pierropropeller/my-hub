import java.io.File as JFile
import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    testOptions { unitTests.isReturnDefaultValues = true }
    namespace = "app.mollyhub"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.molly.hub"
        minSdk = 31
        targetSdk = 36
        versionCode = 66
        versionName = "0.21.2"
        // The phone is arm64; skipping other ABIs keeps the APK (and the bundled cloudflared) small.
        ndk { abiFilters += "arm64-v8a" }
    }

    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("cloudflared/jniLibs"))

    signingConfigs {
        // A fixed debug key checked into the repo, so every CI build can be
        // installed over the previous one without uninstalling (and losing data).
        // It is NOT a secret — it's the standard Android debug key format.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Google Play upload key. CI writes it from repository secrets; it never lives in git.
        // Without the secrets the `play` build is simply not signed for upload (local builds still work).
        val uploadStore = System.getenv("PLAY_UPLOAD_STORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
        if (uploadStore != null) create("upload") {
            storeFile = uploadStore
            storePassword = System.getenv("PLAY_UPLOAD_STORE_PASSWORD")
            keyAlias = System.getenv("PLAY_UPLOAD_KEY_ALIAS")
            keyPassword = System.getenv("PLAY_UPLOAD_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            // Installs next to the real app, so a restore build can be tried without touching its data.
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
        // Same as release, but signed with the Play upload key: `bundlePlay` makes the AAB for Google Play.
        // The GitHub release APK keeps the committed key so sideloaded installs still update in place.
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.findByName("upload")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        // Extract native libs to disk so the bundled cloudflared can be executed.
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/*.kotlin_module")
    }
    buildFeatures {
        compose = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.androidx.work)
    implementation(libs.androidx.webkit)
    implementation(libs.mlkit.text.zh)
    implementation(libs.mlkit.text.ja)
    implementation(libs.play.services.location)
    implementation(libs.osmdroid)
    implementation(libs.health.connect)
    testImplementation(libs.junit)
    // Android's org.json is a stub on the JVM; use the real one in unit tests.
    testImplementation(libs.org.json)
}

// Cloudflare Tunnel client, shipped inside the APK as a "native library" so Android lets the app run it.
// Downloaded at build time (pinned + checksummed) instead of committing a 38 MB binary.
val cloudflaredVersion = "2026.11.1"
val cloudflaredSha256 = "b155cec3e48e489cfb8e5c602769fb8c771083018d8881d68b4d18a791567c5a"
val fetchCloudflared by tasks.registering {
    val out = layout.buildDirectory.file("cloudflared/jniLibs/arm64-v8a/libcloudflared.so")
    outputs.file(out)
    doLast {
        val f = out.get().asFile
        fun sha(file: JFile): String = MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes()).joinToString("") { b -> "%02x".format(b) }
        if (f.exists() && sha(f) == cloudflaredSha256) return@doLast
        f.parentFile.mkdirs()
        val url = URI("https://github.com/cloudflare/cloudflared/releases/download/$cloudflaredVersion/cloudflared-linux-arm64").toURL()
        url.openStream().use { input -> f.outputStream().use { input.copyTo(it) } }
        check(sha(f) == cloudflaredSha256) { "cloudflared checksum mismatch" }
    }
}
tasks.named("preBuild") { dependsOn(fetchCloudflared) }
