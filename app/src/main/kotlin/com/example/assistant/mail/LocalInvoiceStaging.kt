package com.example.assistant.mail

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.assistant.invoice.AttachmentFileName
import com.example.assistant.invoice.FileNameSanitizer
import java.io.File
import java.io.InputStream
import java.util.UUID

/** 已复制到暂存区的本地附件；fileName 已净化，原文件保持不动。 */
internal data class LocalStagedFile(
  val fileName: String,
  val file: File,
  val sizeBytes: Long,
)

/** 一次本地选择的读取结果；失败的 URI 记 warning，不产票、不发送。 */
internal data class LocalStagingResult(
  val files: List<LocalStagedFile> = emptyList(),
  val warnings: List<String> = emptyList(),
)

/**
 * 本地导入暂存：全部放 cacheDir/local_invoice_import，绝不复用 files/invoices。
 *
 * 一次导入一个 session 目录；发送成功、取消后删该 session，进程异常退出后的残留由冷启动 prune。
 */
internal object LocalImportWorkspace {
  private const val ROOT_NAME = "local_invoice_import"

  fun root(cacheDir: File): File = File(cacheDir, ROOT_NAME)

  fun newSession(cacheDir: File): File {
    val root = root(cacheDir)
    root.deleteRecursively()
    val session = File(root, "session-" + UUID.randomUUID().toString())
    session.mkdirs()
    return session
  }

  fun prune(cacheDir: File): Int {
    val root = root(cacheDir)
    if (!root.exists()) return 0
    val count = root.listFiles().orEmpty().count { it.deleteRecursively() }
    root.deleteRecursively()
    return count
  }
}

/**
 * 把系统分享/文件选择器给的 content:// 流式复制到暂存目录，并做格式与大小校验。
 *
 * 不申请存储权限、不直接读微信私有目录；只认 PDF/OFD/XML/ZIP，PDF 与 ZIP/OFD 校验魔数。
 */
internal class LocalInvoiceStager(context: Context) {
  private val resolver: ContentResolver = context.applicationContext.contentResolver

  fun stage(sessionDir: File, uris: List<Uri>): LocalStagingResult {
    val files = mutableListOf<LocalStagedFile>()
    val warnings = mutableListOf<String>()
    var totalBytes = 0L
    uris.forEachIndexed { index, uri ->
      val rawName = resolveDisplayName(uri) ?: "第 ${index + 1} 个文件"
      when (val outcome = stageOne(sessionDir, uri, index, totalBytes)) {
        is StageOutcome.Accepted -> {
          totalBytes += outcome.file.sizeBytes
          files += outcome.file
        }
        is StageOutcome.Rejected -> {
          warnings += "$rawName：${outcome.reason}"
          Log.w(TAG, "reject local file index=$index reason=${outcome.reason}")
        }
      }
    }
    return LocalStagingResult(files, warnings)
  }

  private fun stageOne(
    sessionDir: File,
    uri: Uri,
    index: Int,
    alreadyBytes: Long,
  ): StageOutcome {
    val mime = runCatching { resolver.getType(uri) }.getOrNull()
    val originalName = resolveDisplayName(uri)
    val fileName = resolveFileName(originalName, mime, index)
    val extension = AttachmentFileName.extension(fileName)
    if (extension !in ALLOWED_EXTENSIONS) {
      return StageOutcome.Rejected("不是支持的发票文件类型（PDF/OFD/XML/ZIP）")
    }

    val directory = File(File(sessionDir, "inputs"), index.toString()).apply { mkdirs() }
    val target = File(directory, fileName)
    val bytes =
      try {
        resolver.openInputStream(uri)?.use { input ->
          copyWithLimits(input, target, MAX_FILE_BYTES, MAX_TOTAL_BYTES - alreadyBytes)
        } ?: return StageOutcome.Rejected("无法读取文件")
      } catch (error: Exception) {
        target.delete()
        val reason =
          (error as? LocalFileTooLargeException)?.message
            ?: "读取失败：${error.javaClass.simpleName}"
        return StageOutcome.Rejected(reason)
      }
    if (bytes <= 0L) {
      target.delete()
      return StageOutcome.Rejected("文件为空")
    }
    val magicMatches = runCatching { matchesMagic(target, extension) }.getOrDefault(false)
    if (!magicMatches) {
      target.delete()
      return StageOutcome.Rejected("文件内容与 $extension 格式不符")
    }
    return StageOutcome.Accepted(LocalStagedFile(fileName, target, bytes))
  }

  private fun copyWithLimits(
    input: InputStream,
    target: File,
    maxFileBytes: Long,
    remainingTotalBytes: Long,
  ): Long {
    var total = 0L
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    target.outputStream().use { output ->
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxFileBytes) throw LocalFileTooLargeException("单个文件超过 40MB")
        if (total > remainingTotalBytes) throw LocalFileTooLargeException("本次文件总大小超过 512MB")
        output.write(buffer, 0, read)
      }
    }
    return total
  }

  private fun resolveDisplayName(uri: Uri): String? {
    val queried =
      runCatching {
          resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
          }
        }
        .getOrNull()
    val fallback = uri.lastPathSegment
    return AttachmentFileName.decode(queried ?: fallback)
  }

  private fun resolveFileName(rawName: String?, mime: String?, index: Int): String {
    val sanitized = rawName?.let(FileNameSanitizer::sanitize).orEmpty()
    val base = sanitized.ifEmpty { "导入文件-${index + 1}" }
    if (AttachmentFileName.extension(base).isNotEmpty()) return base
    val extension =
      when (mime?.lowercase()) {
        "application/pdf" -> "pdf"
        "application/zip",
        "application/x-zip-compressed" -> "zip"
        "application/ofd" -> "ofd"
        "text/xml",
        "application/xml" -> "xml"
        else -> return base
      }
    return "$base.$extension"
  }

  private fun matchesMagic(file: File, extension: String): Boolean {
    val prefix =
      when (extension) {
        "pdf" -> PDF_MAGIC
        "ofd", "zip" -> ZIP_MAGIC
        "xml" -> return true
        else -> return false
      }
    val actual = ByteArray(prefix.size)
    file.inputStream().use { input ->
      var offset = 0
      while (offset < actual.size) {
        val read = input.read(actual, offset, actual.size - offset)
        if (read < 0) return false
        offset += read
      }
    }
    return actual.contentEquals(prefix)
  }

  private sealed interface StageOutcome {
    data class Accepted(val file: LocalStagedFile) : StageOutcome

    data class Rejected(val reason: String) : StageOutcome
  }

  private class LocalFileTooLargeException(message: String) : Exception(message)

  companion object {
    const val TAG = "LocalInvoiceStager"
    const val MAX_FILE_BYTES = 40L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 512L * 1024 * 1024
    private val ALLOWED_EXTENSIONS = setOf("pdf", "ofd", "xml", "zip")
    private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4b, 0x03, 0x04)
  }
}
