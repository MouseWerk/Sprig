import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
  kotlin("jvm") version libs.versions.kotlin.get()
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  id("org.jetbrains.compose") version "1.13.0"
}

// The learning logic, storage and device sync are the Android app's own files.
// The version is the app's too: the sync decides by it what the other device understands.
val shared = file("../app/src/main/java")
val appVersion = Regex("versionName = \"([^\"]+)\"").find(file("../app/build.gradle.kts").readText())!!.groupValues[1]
version = appVersion

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

sourceSets {
  main {
    kotlin.srcDir(shared)
    kotlin.include("com/mousewerk/sprig/domain/**", "com/mousewerk/sprig/data/**", "com/mousewerk/sprig/sync/**",
      "com/mousewerk/sprig/ui/Theme.kt", "com/mousewerk/sprig/ui/RichText.kt", "com/mousewerk/sprig/ui/Icons.kt", "com/mousewerk/sprig/desktop/**")
    kotlin.exclude("com/mousewerk/sprig/data/AndroidSql.kt")
    resources.srcDir("../app/src/main/resources")
  }
  test {
    kotlin.srcDir("../app/src/test/java")
    resources.srcDir("../app/src/test/resources")
  }
}

val versionFile = tasks.register("versionFile") {
  val out = layout.buildDirectory.dir("generated/version")
  val text = appVersion
  inputs.property("version", text)
  outputs.dir(out)
  doLast { out.get().file("sprig-version.txt").asFile.apply { parentFile.mkdirs(); writeText(text) } }
}
sourceSets.main { resources.srcDir(versionFile) }

dependencies {
  implementation(compose.desktop.currentOs)
  implementation("org.jetbrains.compose.material3:material3:1.13.0")
  implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
  implementation(libs.kotlinx.serialization.json)
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
  implementation(libs.zxing.core)
  implementation(libs.zstd.jni)
  implementation(libs.sqlite.jdbc)
  implementation("org.apache.pdfbox:pdfbox:3.0.5")
  testImplementation(libs.junit)
}

tasks.test {
  maxHeapSize = "1g"
  maxParallelForks = 3
  testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

compose.desktop {
  application {
    mainClass = "com.mousewerk.sprig.desktop.MainKt"
    jvmArgs += listOf("-Xmx1g", "-Dfile.encoding=UTF-8")
    nativeDistributions {
      targetFormats(TargetFormat.Msi, TargetFormat.Dmg)
      packageName = "Sprig"
      packageVersion = appVersion
      description = "Flashcards with spaced repetition"
      vendor = "Mousewerk"
      copyright = "© Mousewerk"
      licenseFile.set(file("../LICENSE"))
      // jdk.crypto.ec: without it no HTTPS connection to GitHub
      modules("java.instrument", "java.management", "java.naming", "java.sql", "jdk.crypto.ec", "jdk.unsupported")
      fileAssociation("application/x-sprig", "sprig", "Sprig Deck")
      windows {
        iconFile.set(file("icons/sprig.ico"))
        // Never change it: by this a new version replaces the old one
        upgradeUuid = "5db2b5ac-e65d-4575-bc93-002c627639d9"
        perUserInstall = true
        menu = true
        shortcut = true
      }
      macOS {
        iconFile.set(file("icons/sprig.icns"))
        bundleID = "com.mousewerk.sprig.desktop"
        appCategory = "public.app-category.education"
        infoPlist { extraKeysRawXml = "<key>NSLocalNetworkUsageDescription</key><string>Sprig syncs with your phone over your own Wi-Fi.</string>" }
      }
    }
  }
}
