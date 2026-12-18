package com.example.assistant

import android.app.Application
import android.util.Log
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.mail.LocalImportWorkspace
import com.example.assistant.share.CurrentActivity

/**
 * 冷启动兜底：删掉上一进程留在 `archives/` 的 ZIP（README §4.5.5），以及本地发票导入
 * 暂存区 `cache/local_invoice_import/` 的残留。统计模块的 `exports/` 永不触碰。
 */
class AssistantApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    // 分享面板要从当前 Activity 启动，才能让「分享完返回本 App」成立。
    CurrentActivity.register(this)
    InvoiceScanner.pruneSharedArtifacts(this)
    val pruned = LocalImportWorkspace.prune(cacheDir)
    if (pruned > 0) Log.i("AssistantApplication", "pruned local import sessions=$pruned")
  }
}
