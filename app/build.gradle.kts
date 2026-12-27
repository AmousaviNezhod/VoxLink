plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.roborazzi)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) }

  defaultConfig {
    applicationId = "com.aistudio.voxlink.vxcomm"
    minSdk = 24
    targetSdk = 36
    versionCode = 5
    versionName = "1.4.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    externalNativeBuild {
      cmake {
        arguments += listOf("-DANDROID_STL=c++_shared")
        cppFlags += listOf("-std=c++17", "-fexceptions", "-frtti")
      }
    }
    ndk {
      // Film-production fleet: arm64 phones are the norm; include armv7 + x86_64
      // for older handsets and emulator testing.
      abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
    }
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    if (rootProject.file("debug.keystore").exists()) create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug { signingConfigs.findByName("debugConfig")?.let { signingConfig = it } }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }

  // Native C++ audio engine (Oboe prebuilt + Opus source, engine code in app/src/main/cpp)
  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = "3.31.6"
    }
  }

  packaging {
    jniLibs { useLegacyPackaging = false }
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { test ->
        // The Windows user path contains '!' (C:\Users\AM!R\...), which
        // JarFile/ZipFS treats as a jar-entry separator — Robolectric's native
        // runtime loader then fails on C:\Users\AM. Point its maven cache and
        // tmpdir at '!'-free project-local paths.
        test.systemProperty(
          "robolectric.dependency.dir",
          file("${rootDir}/.robo-deps").absolutePath
        )
        test.systemProperty("java.io.tmpdir", file("${rootDir}/.robo-tmp").absolutePath)
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Dependencies that are not needed by the native voice engine are kept
// commented out so they can be restored without archaeology if the app ever
// grows a cloud or database tier.
dependencies {
  // Native audio engine: Oboe is vendored as prebuilt shared libs under
  // app/src/main/cpp/third_party/oboe_prebuilt (extracted from the oboe-1.9.0
  // AAR prefab payload) — no prefab CLI / maven dependency needed. Opus is
  // vendored as C source under app/src/main/cpp/third_party/opus.

  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))      // no cloud tier in this app
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)            // no database tier
  // implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)              // no HTTP tier
  // implementation(libs.firebase.ai)                  // no cloud tier
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)         // no HTTP tier
  // implementation(libs.moshi.kotlin)                // no HTTP tier
  // implementation(libs.okhttp)                       // no HTTP tier
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)                     // no HTTP tier
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  // "ksp"(libs.androidx.room.compiler)               // no @Database/@Dao anywhere
  // "ksp"(libs.moshi.kotlin.codegen)                  // no @JsonClass anywhere
}

dependencies { implementation("androidx.concurrent:concurrent-futures:1.2.0") }
dependencies { implementation("androidx.collection:collection:1.4.2") }
dependencies { implementation("androidx.annotation:annotation:1.9.1") }

