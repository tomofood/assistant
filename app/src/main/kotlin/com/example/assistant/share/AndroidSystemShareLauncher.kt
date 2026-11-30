package com.example.assistant.share

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File

/**
 * 系统分享面板的生产实现：FileProvider 生成 URI，`Intent.ACTION_SEND` + chooser。
 *
 * 从当前 Activity 启动、**不加** `FLAG_ACTIVITY_NEW_TASK`：
 * 这样 chooser 与目标应用盖在本页之上，分享完按返回回到本 App（发票 / 报销 / 记录 / 拍照都一样）。
 * 取不到 Activity（例如后台任务）时才退回旧行为，否则会直接崩溃。
 */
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
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      val activity = CurrentActivity.get()
      if (activity != null) {
        activity.startActivity(chooser)
      } else {
        appContext.startActivity(chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      }
      true
    }.onFailure {
      Log.w(TAG, "system share failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(false)

  private companion object {
    const val TAG = "SystemShare"
  }
}
