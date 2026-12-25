import java.io.File
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

val rawAppVersion = rootProject.file("VERSION")
  .takeIf { it.isFile }
  ?.readText()
  ?.trim()
  ?.removePrefix("v")
  ?.ifBlank { null }
  ?: "1.0.0"

val appVersionParts = rawAppVersion.split(".").map { it.toIntOrNull() ?: 0 }
val computedAppVersionCode =
  appVersionParts.getOrElse(0) { 0 } * 100_000 +
    appVersionParts.getOrElse(1) { 0 } * 1_000 +
    appVersionParts.getOrElse(2) { 0 }

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
  if (keystorePropsFile.isFile) {
    keystorePropsFile.inputStream().use { load(it) }
  }
}

val releaseStoreFilePath = keystoreProps.getProperty("storeFile")
  ?: System.getenv("SIGNING_STORE_FILE")
val releaseStorePassword = keystoreProps.getProperty("storePassword")
  ?: System.getenv("SIGNING_STORE_PASSWORD")
val releaseKeyAlias = keystoreProps.getProperty("keyAlias")
  ?: System.getenv("SIGNING_KEY_ALIAS")
val releaseKeyPassword = keystoreProps.getProperty("keyPassword")
  ?: System.getenv("SIGNING_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFilePath.isNullOrBlank() &&
  !releaseStorePassword.isNullOrBlank() &&
  !releaseKeyAlias.isNullOrBlank() &&
  !releaseKeyPassword.isNullOrBlank()

android {
  namespace = "com.mohen.mophotos"
  compileSdk = 37
  defaultConfig {
    applicationId = "com.mohen.mophotos"
    minSdk = 29
    targetSdk = 35
    versionCode = computedAppVersionCode.coerceAtLeast(1)
    versionName = rawAppVersion
    buildConfigField("String", "GITHUB_REPO", "\"mohen-ink/MoPrivatePhotos\"")
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        val candidate = File(releaseStoreFilePath!!)
        storeFile = if (candidate.isAbsolute) candidate else rootProject.file(releaseStoreFilePath)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      signingConfig = if (hasReleaseSigning) {
        signingConfigs.getByName("release")
      } else {
        signingConfigs.getByName("debug")
      }
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)

  // Compose UI
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  debugImplementation(libs.androidx.compose.ui.tooling)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Room Database
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)

  // Biometric, DataStore, SAF & EXIF
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.documentfile)
  implementation(libs.androidx.exifinterface)

  // Media3 ExoPlayer
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.ui)
  implementation(libs.androidx.media3.common)

  // Coil 3 + Telephoto Subsampled Zoom
  implementation(libs.coil.compose)
  implementation(libs.coil.gif)
  implementation(libs.coil.video)
  implementation(libs.telephoto.zoomable.coil3)

  // QR Code generation for LAN Wi-Fi transfer
  implementation(libs.zxing.core)

  // Tests
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
