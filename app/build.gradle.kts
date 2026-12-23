import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.mousewerk.sprig"
  compileSdk { version = release(37) { minorApiLevel = 2 } }

  defaultConfig {
    applicationId = "com.mousewerk.sprig"
    minSdk = 26
    targetSdk = 36
    versionCode = 40
    versionName = "3.1.2"
  }

  // The release key comes from keystore.properties (never in git). Without it
  // the release build is signed with this computer's debug key, so it installs.
  val keys = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }
  signingConfigs {
    if (keys != null) create("upload") {
      storeFile = rootProject.file(keys.getProperty("storeFile"))
      storePassword = keys.getProperty("storePassword")
      keyAlias = keys.getProperty("keyAlias")
      keyPassword = keys.getProperty("keyPassword")
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      isDebuggable = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName(if (keys != null) "upload" else "debug")
    }
  }

  buildFeatures { compose = true; buildConfig = true }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  testOptions { unitTests.isReturnDefaultValues = true }
  packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin") }
  lint { checkReleaseBuilds = false }
}

// The finished app under its public name: app/build/release/Sprig-v<version>.apk
val apkName = "Sprig-v${android.defaultConfig.versionName}.apk"
val namedApk = tasks.register<Sync>("namedApk") {
  val name = apkName
  from(layout.buildDirectory.dir("outputs/apk/release")) { include("*.apk") }
  into(layout.buildDirectory.dir("release"))
  rename { name }
}
val debugSigned = !rootProject.file("keystore.properties").exists()
tasks.matching { it.name == "assembleRelease" }.configureEach {
  finalizedBy(namedApk)
  val warn = debugSigned
  val name = apkName
  doLast {
    if (warn) logger.warn("\nWARNING: $name is signed with this computer's DEBUG key (there is no keystore.properties).\n" +
      "It can't be installed over Sprig 2.x, and a later version signed with the real key can't be installed over it.\n")
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.splashscreen)
  implementation(platform(libs.compose.bom))
  implementation(libs.compose.ui)
  implementation(libs.compose.material3)
  implementation(libs.compose.material.icons)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.camera.camera2)
  implementation(libs.camera.lifecycle)
  implementation(libs.camera.view)
  implementation(libs.zxing.core)
  implementation(libs.zstd.jni) { artifact { type = "aar" } }
  testImplementation(libs.junit)
  testImplementation(libs.sqlite.jdbc)
  testImplementation(libs.zstd.jni)
}
