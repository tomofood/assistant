package com.example.assistant

import android.app.Application
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.share.CurrentActivity

/**
 * 冷启动兜底：删掉上一进程留在 `archives/` 的 ZIP（README §4.5.5）。
 *
 * 90 秒延迟删除的定时器只活在进程里，进程被杀后文件会留下来；这里在进程启动时统一清理。
 * 统计模块的 `exports/` 永不触碰。
 */
class AssistantApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    // 分享面板要从当前 Activity 启动，才能让「分享完返回本 App」成立。
    CurrentActivity.register(this)
    InvoiceScanner.pruneSharedArtifacts(this)
  }
}
