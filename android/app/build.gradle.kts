import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
  if (keystorePropertiesFile.isFile) {
    keystorePropertiesFile.inputStream().use { load(it) }
  }
}

fun signingProp(propKey: String, envKey: String): String? =
  keystoreProperties.getProperty(propKey)?.takeIf { it.isNotBlank() }
    ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

val releaseStorePath = signingProp("storeFile", "SOUNDWAVE_KEYSTORE_PATH")
val releaseStorePassword = signingProp("storePassword", "SOUNDWAVE_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingProp("keyAlias", "SOUNDWAVE_KEY_ALIAS")
val releaseKeyPassword = signingProp("keyPassword", "SOUNDWAVE_KEY_PASSWORD")
val hasReleaseSigning = !releaseStorePath.isNullOrBlank() &&
  !releaseStorePassword.isNullOrBlank() &&
  !releaseKeyAlias.isNullOrBlank() &&
  !releaseKeyPassword.isNullOrBlank()
val allowDebugSigningForRelease = providers.gradleProperty("allowDebugSigning")
  .map { it.equals("true", ignoreCase = true) }
  .getOrElse(false)

android {
  namespace = "dev.soundwave.app"
  compileSdk = 36
  ndkVersion = "29.0.14206865"

  defaultConfig {
    applicationId = "dev.soundwave.app"
    minSdk = 26
    targetSdk = 36
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    versionCode = providers.gradleProperty("versionCode").map { it.toInt() }.getOrElse(24)
    versionName = providers.gradleProperty("versionName").getOrElse("1.4.0")
    ndk {
      abiFilters += "arm64-v8a"
    }
  }

  // Language is chosen inside SoundWave, independently of the device language.
  bundle {
    language {
      enableSplit = false
    }
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = rootProject.file(releaseStorePath!!)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    debug {
      applicationIdSuffix = ".debug"
    }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      signingConfig = when {
        hasReleaseSigning -> signingConfigs.getByName("release")
        allowDebugSigningForRelease -> signingConfigs.getByName("debug")
        else -> null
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

  lint {
    abortOnError = true
    checkReleaseBuilds = true
  }

  testOptions {
    unitTests.isReturnDefaultValues = true
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
      excludes += "/META-INF/LICENSE*"
      excludes += "/META-INF/NOTICE*"
      excludes += "DebugProbesKt.bin"
    }
  }
}

kotlin {
  compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
  }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines
  testImplementation(libs.junit)
  testImplementation(libs.android.json)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Rust core via UniFFI (JNA loads libsc_ffi.so from jniLibs)
  implementation(libs.jna) {
    artifact {
      type = "aar"
    }
  }
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.collections.immutable)

  // Media3: real playback (HLS + progressive audio)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.exoplayer.hls)
  implementation(libs.androidx.media3.session)

  // Encrypted session token storage (Android KeyStore-backed)
  implementation(libs.androidx.security.crypto)

  // Account mutations: OkHttp + official DataDome interceptor (solves 403 challenges)
  implementation(libs.datadome.sdk)
  implementation(libs.okhttp)

  // Encode share links offline; no camera or remote QR service.
  implementation(libs.zxing.core)

  // Async image loading with memory + disk caching for SoundCloud artwork & avatars
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)
}
