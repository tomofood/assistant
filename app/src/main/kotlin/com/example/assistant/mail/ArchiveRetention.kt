package com.example.assistant.mail

import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * `archives/` 里 ZIP 的保留策略（README §4.5.5）。
 *
 * - 分享受理成功 → 延迟 [ttlMillis]（默认 90 秒）再删：微信/系统面板返回后才读文件；
 * - 分享失败 → [keep]，留给「再次分享」；
 * - 用户取消本轮 → [deleteNow] 立即删；
 * - 进程被杀 → 定时器随进程消失，由冷启动 `pruneSharedArtifacts()` 兜底。
 *
 * 定时器挂在[process]这种进程级 scope 上，不挂 `viewModelScope`：页面销毁不应提前删掉
 * 微信还没读完的文件。
 */
internal class ArchiveRetention(
  private val scope: CoroutineScope,
  private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
) {
  private val jobs = ConcurrentHashMap<String, Job>()

  /** 分享受理成功：[ttlMillis] 后删除；同一文件重复分享时以最后一次为准。 */
  fun scheduleDeleteAfterShare(file: File) {
    cancel(file)
    val path = file.absolutePath
    jobs[path] = scope.launch {
      delay(ttlMillis)
      val deleted = file.delete()
      jobs.remove(path)
      Log.i(TAG, "ttl elapsed file=${file.name} deleted=$deleted")
    }
    Log.i(TAG, "schedule delete file=${file.name} ttlMs=$ttlMillis")
  }

  /** 分享失败：保留文件供再次分享，同时取消可能存在的旧定时器。 */
  fun keep(file: File) {
    cancel(file)
    Log.i(TAG, "keep file=${file.name} for retry")
  }

  /** 取消本轮：立即删除。 */
  fun deleteNow(file: File) {
    cancel(file)
    val deleted = file.delete()
    Log.i(TAG, "delete now file=${file.name} deleted=$deleted")
  }

  /** 是否有等待执行的删除任务（测试与日志用）。 */
  fun isPending(file: File): Boolean = jobs.containsKey(file.absolutePath)

  private fun cancel(file: File) {
    jobs.remove(file.absolutePath)?.cancel()
  }

  companion object {
    const val TAG = "ArchiveRetention"

    /** README §4.5.5：分享成功后 90 秒再删。 */
    const val DEFAULT_TTL_MILLIS = 90_000L

    /** 进程级 scope：页面/ViewModel 销毁不影响 90 秒倒计时。 */
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val process = ArchiveRetention(processScope)
  }
}
