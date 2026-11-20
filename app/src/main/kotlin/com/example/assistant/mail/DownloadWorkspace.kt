package com.example.assistant.mail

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
 * - `archives/`：最终打包阶段预留。
 */
internal class DownloadWorkspace(private val rootDir: File) {
  val invoicesDir = File(rootDir, "invoices")
  val downloadsDir = File(invoicesDir, ".downloads")
  val extractedDir = File(rootDir, "extracted")
  val archivesDir = File(rootDir, "archives")

  private val indexFile = File(downloadsDir, "index.json")

  fun beginRun() {
    invoicesDir.deleteRecursively()
    extractedDir.deleteRecursively()
    archivesDir.deleteRecursively()
    ensureDirs()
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
    }

    if (expectedBytes < 0L) return null
    val placeholderDir = File(downloadsDir, key)
    val complete = findCompleteFile(placeholderDir, sanitized, expectedBytes) ?: return null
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
    val JSON = Json { ignoreUnknownKeys = true }
  }
}
