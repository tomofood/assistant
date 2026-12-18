package com.example.assistant

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.example.assistant.ui.theme.Theme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    // 必须在 super.onCreate 之前安装，否则系统启动页已经接管窗口。
    installSplashScreen()
    super.onCreate(savedInstanceState)

    // 只在首次创建时消费分享 Intent；旋转/重建时同一 Intent 还在，不能重复导入。
    if (savedInstanceState == null) LocalImportRequests.submit(LocalImportIntentParser.parse(intent))

    enableEdgeToEdge()
    setContent {
      Theme { Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainNavigation(
) } }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    LocalImportRequests.submit(LocalImportIntentParser.parse(intent))
  }
}
