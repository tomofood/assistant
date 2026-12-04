package com.example.assistant.mail

import android.util.Log
import com.example.assistant.invoice.DownloadedAttachment
import com.example.assistant.invoice.FileNameSanitizer
import com.example.assistant.invoice.sha256Prefix16
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 同名且字节数吻合才算完整；半截文件不当完整。 */
internal fun findCompleteFile(dir: File, fileName: String, expectedBytes: Long): File? {
  if (expectedBytes < 0L) return null
  val file = File(dir, fileName)
  return file.takeIf { it.isFile && it.length() == expectedBytes }
}

@Serializable
internal data class DownloadIndex(
  val entries: Map<String, DownloadIndexEntry> = emptyMap(),
)

@Serializable
internal data class DownloadIndexEntry(
  val hash: String,
  val fileName: String,
  val sizeBytes: Long,
)

/**
 * 下载与发票目录管理。
 *
 * 目录：
 * - `invoices/<pdf哈希>/`：最终发票目录（分组阶段生成）；
 * - `invoices/.downloads/<hash>/`：下载暂存；先按 `UID:附件序号` 占位，
 *   算完哈希后重命名为哈希目录；
 * - `extracted/<zip哈希>/`：ZIP 解压；
 * - `archives/`：最终 ZIP，成功分享后延迟 90 秒删（[ArchiveRetention]）；
 * - `exports/`：统计模块用户数据，**永远不碰**（本类只声明，不清理）。
 */
internal class DownloadWorkspace(private val rootDir: File) {
  val invoicesDir = File(rootDir, "invoices")
  val downloadsDir = File(invoicesDir, ".downloads")
  val extractedDir = File(rootDir, "extracted")
  val archivesDir = File(rootDir, "archives")

  private val indexFile = File(downloadsDir, "index.json")

  /**
   * 开始新一轮：清掉上轮所有运行期产物。
   *
   * `invoices/` / `extracted/` 是本轮扫描产物，`archives/` 是上轮待分享的 ZIP；
   * `exports/` 是统计模块的用户数据，**任何清理都不碰**。
   */
  fun beginRun() {
    invoicesDir.deleteRecursively()
    extractedDir.deleteRecursively()
    archivesDir.deleteRecursively()
    ensureDirs()
  }

  /**
   * 本轮结束：删 `invoices/` 与 `extracted/` 运行期暂存。
   *
   * `archives/` 不在这里删：成功分享后由 [ArchiveRetention] 延迟 90 秒删，
   * 分享失败要留给「再次分享」；`exports/` 永不触碰。
   */
  fun endRun() {
    invoicesDir.deleteRecursively()
    extractedDir.deleteRecursively()
    ensureDirs()
    Log.i(TAG, "endRun cleared invoices/extracted")
  }

  /**
   * 用户主动清理：删掉本轮全部运行期产物（invoices/extracted/archives）。
   *
   * `exports/`、`photos/`、`logs/` 都不在本类范围内；返回释放的字节数，便于提示。
   */
  fun clearTemporaryFiles(): Long {
    val freed =
      listOf(invoicesDir, extractedDir, archivesDir).sumOf { dir ->
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
      }
    invoicesDir.deleteRecursively()
    extractedDir.deleteRecursively()
    archivesDir.deleteRecursively()
    ensureDirs()
    Log.i(TAG, "clearTemporaryFiles freed=$freed")
    return freed
  }

  /** 冷启动兜底：上一进程留下的 ZIP 不可能还有人在读，最后进程级定时器也已随进程消失。 */
  fun pruneSharedArtifacts(): Int {
    val deleted = archivesDir.listFiles().orEmpty().count { it.deleteRecursively() }
    archivesDir.mkdirs()
    Log.i(TAG, "pruneSharedArtifacts deleted=$deleted")
    return deleted
  }

  fun ensureDirs() {
    invoicesDir.mkdirs()
    downloadsDir.mkdirs()
    extractedDir.mkdirs()
    archivesDir.mkdirs()
  }

  fun key(uid: Long, attachmentIndex: Int): String = "$uid:$attachmentIndex"

  fun findReusable(
    uid: Long,
    attachmentIndex: Int,
    originalFileName: String,
    expectedBytes: Long,
  ): DownloadedAttachment? {
    val key = key(uid, attachmentIndex)
    val sanitized = FileNameSanitizer.sanitize(originalFileName)
    val entry = loadIndex().entries[key]
    if (entry != null) {
      val expected = if (expectedBytes >= 0L) expectedBytes else entry.sizeBytes
      val file = findCompleteFile(File(downloadsDir, entry.hash), entry.fileName, expected)
      if (file != null) {
        return DownloadedAttachment(
          uid = uid,
          attachmentIndex = attachmentIndex,
          fileName = originalFileName,
          file = file,
          contentHash = entry.hash,
          sizeBytes = file.length(),
          reused = true,
        )
      }
      Log.i(
        TAG,
        "reuse miss key=$key name=$originalFileName reason=index-size hash=${entry.hash} expected=$expected",
      )
    } else {
      Log.i(TAG, "reuse miss key=$key name=$originalFileName reason=no-index expected=$expectedBytes")
    }

    if (expectedBytes < 0L) return null
    val placeholderDir = File(downloadsDir, key)
    val complete = findCompleteFile(placeholderDir, sanitized, expectedBytes)
    if (complete == null) {
      Log.i(
        TAG,
        "reuse miss key=$key name=$originalFileName reason=placeholder-mismatch expected=$expectedBytes",
      )
      return null
    }
    val hash = complete.sha256Prefix16()
    return completeDownload(
      uid = uid,
      attachmentIndex = attachmentIndex,
      originalFileName = originalFileName,
      sanitizedFileName = sanitized,
      sourceFile = complete,
      contentHash = hash,
    ).copy(reused = true)
  }

  fun completeDownload(
    uid: Long,
    attachmentIndex: Int,
    originalFileName: String,
    sanitizedFileName: String,
    sourceFile: File,
    contentHash: String,
  ): DownloadedAttachment {
    val targetDir = File(downloadsDir, contentHash)
    targetDir.mkdirs()
    val target = File(targetDir, sanitizedFileName)

    if (target.isFile && target.length() == sourceFile.length()) {
      sourceFile.delete()
    } else {
      if (target.exists()) target.delete()
      if (sourceFile.absolutePath != target.absolutePath) {
        if (!sourceFile.renameTo(target)) {
          sourceFile.copyTo(target, overwrite = true)
          sourceFile.delete()
        }
      }
    }

    val current = loadIndex().entries.toMutableMap()
    current[key(uid, attachmentIndex)] =
      DownloadIndexEntry(hash = contentHash, fileName = sanitizedFileName, sizeBytes = target.length())
    saveIndex(current)

    return DownloadedAttachment(
      uid = uid,
      attachmentIndex = attachmentIndex,
      fileName = originalFileName,
      file = target,
      contentHash = contentHash,
      sizeBytes = target.length(),
      reused = false,
    )
  }

  private fun loadIndex(): DownloadIndex {
    if (!indexFile.isFile) return DownloadIndex()
    return runCatching {
      JSON.decodeFromString(DownloadIndex.serializer(), indexFile.readText())
    }.getOrDefault(DownloadIndex())
  }

  private fun saveIndex(entries: Map<String, DownloadIndexEntry>) {
    downloadsDir.mkdirs()
    val temp = File(downloadsDir, "index.json.tmp")
    temp.writeText(JSON.encodeToString(DownloadIndex.serializer(), DownloadIndex(entries)))
    if (!temp.renameTo(indexFile)) {
      temp.copyTo(indexFile, overwrite = true)
      temp.delete()
    }
  }

  private companion object {
    const val TAG = "DownloadWorkspace"
    val JSON = Json { ignoreUnknownKeys = true }
  }
}
