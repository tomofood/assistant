import java.io.StringReader
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

// 本地配置：微信 AppID 只从 local.properties 读取，不硬编码、不入库。
// providers.fileContents 让该文件成为配置缓存（configuration cache）的跟踪输入。
val localPropertiesText =
  providers
    .fileContents(rootProject.layout.projectDirectory.file("local.properties"))
    .asText
    .orNull

val localProperties =
  Properties().apply { localPropertiesText?.let { load(StringReader(it)) } }

fun localString(key: String): String =
  localProperties
    .getProperty(key, "")
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

val wechatAppId: String = localString("wechat.appId")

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

android {
  namespace = "com.example.assistant"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.example.assistant"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    buildConfigField("String", "WECHAT_APP_ID", "\"$wechatAppId\"")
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

  // 微信 OpenSDK：只用于分享 ZIP 到会话，AppID 未配置时由 ShareCoordinator 回退系统面板
  implementation(libs.wechat.sdk.android)
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}
