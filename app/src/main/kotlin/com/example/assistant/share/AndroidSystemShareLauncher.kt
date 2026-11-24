package com.example.assistant.share

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File

/** 系统分享面板：文件通过 FileProvider 暴露，只授予读权限。 */
class AndroidSystemShareLauncher(
  context: Context,
) : SystemShareLauncher {
  private val appContext = context.applicationContext

  override fun launch(file: File, mime: String, chooserTitle: String): Boolean =
    runCatching {
      val uri =
        FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
      val send =
        Intent(Intent.ACTION_SEND).apply {
          type = mime
          putExtra(Intent.EXTRA_STREAM, uri)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      val chooser =
        Intent.createChooser(send, chooserTitle).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      appContext.startActivity(chooser)
      true
    }.onFailure {
      Log.w(TAG, "system share failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(false)

  private companion object {
    const val TAG = "SystemShare"
  }
}
