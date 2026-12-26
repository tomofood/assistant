import java.io.StringReader
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

// 正式签名：key.properties 不入库；文件缺失或字段不全时回退 debug 签名（README §5.3）。
val keyPropertiesFile = rootProject.layout.projectDirectory.file("key.properties")
val keyPropertiesText = providers.fileContents(keyPropertiesFile).asText.orNull
val keyProperties =
  Properties().apply { keyPropertiesText?.let { load(StringReader(it)) } }
val releaseStorePath = keyProperties.getProperty("storeFile").orEmpty().trim()
val hasReleaseSigning =
  !keyPropertiesText.isNullOrBlank() &&
    releaseStorePath.isNotBlank() &&
    keyProperties.getProperty("storePassword").orEmpty().isNotBlank() &&
    keyProperties.getProperty("keyAlias").orEmpty().isNotBlank() &&
    keyProperties.getProperty("keyPassword").orEmpty().isNotBlank()

// 版本号：改根目录 version.properties 并提交；缺失时回退 1 / "1.0"。
// 用 providers.fileContents 读取，保证 configuration cache 会随文件变化失效。
val versionPropertiesFile = rootProject.layout.projectDirectory.file("version.properties")
val versionPropertiesText = rootProject.providers.fileContents(versionPropertiesFile).asText.orNull
val versionProperties =
  Properties().apply { versionPropertiesText?.let { load(StringReader(it)) } }
val appVersionCode = versionProperties.getProperty("versionCode")?.trim()?.toIntOrNull() ?: 1
val appVersionName =
  versionProperties.getProperty("versionName")?.trim()?.takeIf { it.isNotEmpty() } ?: "1.0"

// 默认只打真机架构 arm64-v8a；可用 -PtargetAbi=<abi> 覆盖。
val targetAbi =
  providers.gradleProperty("targetAbi").orNull?.trim()?.takeIf { it.isNotEmpty() } ?: "arm64-v8a"

android {
  namespace = "com.example.assistant"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.example.assistant"
    minSdk = 24
    targetSdk = 36
    versionCode = appVersionCode
    versionName = appVersionName
    ndk {
      abiFilters += targetAbi
    }
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = rootProject.file(releaseStorePath)
        storePassword = keyProperties.getProperty("storePassword")
        keyAlias = keyProperties.getProperty("keyAlias")
        keyPassword = keyProperties.getProperty("keyPassword")
      }
    }
  }

  buildTypes {
    release {
      signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "release" else "debug")
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  if (!hasReleaseSigning) {
    logger.warn("WARNING: key.properties 缺失或字段不完整，release 回退 debug 签名（README §5.3）")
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
      pickFirsts += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
    }
  }

  // 本地打包 release 不自动跑 lintVital；lint 需要时单独跑 lintDebug。
  lint {
    checkReleaseBuilds = false
  }

  // JVM 单测里 android.util.Log 只是桩：返回默认值即可，不改变任何业务逻辑。
  testOptions {
    unitTests.isReturnDefaultValues = true
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.core.splashscreen)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.core)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // Core library desugaring：minSdk 24 上提供 java.time
  coreLibraryDesugaring(libs.desugar.jdk.libs)

  // Room：本地持久化
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)

  // 加密键值存储：DataStore + Tink（不再使用已废弃的 EncryptedSharedPreferences）
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.tink.android)

  // JSON 序列化（插件已在 plugins 块启用）
  implementation(libs.kotlinx.serialization.json)

  // IMAP：先只引入 Jakarta Mail 实现，连接骨架后续补
  implementation(libs.angus.mail)

  // PDF 文本提取：tom-roush 的 PDFBox Android 移植版（桌面版依赖 java.awt，不可直接用）
  implementation(libs.pdfbox.android)

  // 现场拍照：CameraX 预览/拍照 + EXIF 方向修正（华为机无 GMS，定位走 LocationManager）
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.androidx.exifinterface)
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}