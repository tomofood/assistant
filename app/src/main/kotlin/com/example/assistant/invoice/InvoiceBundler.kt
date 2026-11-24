package com.example.assistant.invoice

import android.util.Log
import com.example.assistant.mail.ReadCancellation
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.math.BigDecimal
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 打包计划：交给「打包前列表」显示，也决定最终文件名。
 *
 * @property rows 进入打包的发票（一行一张 PDF）。
 * @property pdfCount 「共 N 张」里的 N，**只数 PDF**，不数 OFD/XML/ZIP 容器。
 * @property totalCents 分累加后的合计；任一金额为 null 时整体为 null —— 绝不用部分和。
 * @property fileName README §4.5.2 的命名：全有金额写金额，任一缺失就不写。
 */
data class BundlePlan(
  val rows: List<InvoicePreview>,
  val pdfCount: Int,
  val totalCents: Int?,
  val fileName: String,
) {
  val missingAmountCount: Int
    get() = rows.count { it.amountCents == null }

  /** 合计展示文本（元，两位小数）；金额不全时返回 null。 */
  val totalYuan: String?
    get() = totalCents?.let { yuanOf(it) }

  companion object {
    fun of(invoices: List<InvoicePreview>): BundlePlan {
      val pdfCount = invoices.size
      val allPresent = invoices.all { it.amountCents != null }
      val totalCents =
        if (allPresent) invoices.sumOf { it.amountCents?.toLong() ?: 0L }.takeIf { it <= Int.MAX_VALUE }?.toInt()
        else null
      return BundlePlan(
        rows = invoices,
        pdfCount = pdfCount,
        totalCents = totalCents,
        fileName = fileNameOf(pdfCount, totalCents),
      )
    }

    /**
     * `发票-共4张-123.00.zip`；任一金额读不出 → `发票-共4张.zip`。
     *
     * 金额按分累加后 /100，固定两位小数（`123.4` 也写 `123.40`），不用部分和。
     */
    fun fileNameOf(pdfCount: Int, totalCents: Int?): String =
      if (totalCents == null) {
        "发票-共${pdfCount}张.zip"
      } else {
        "发票-共${pdfCount}张-${yuanOf(totalCents)}.zip"
      }

    internal fun yuanOf(cents: Int): String =
      BigDecimal.valueOf(cents.toLong(), 2).toPlainString()
  }
}

/** 打包结果。 */
data class BundleResult(
  val file: File,
  val plan: BundlePlan,
  /** ZIP 内条目名，就是 PDF 原始文件名；重名时自动加 ` (2)` 后缀。 */
  val entryNames: List<String>,
  /** 被跳过的条目（单文件超 40MB、文件缺失），每条都带原因。 */
  val skipped: List<String>,
  val sizeBytes: Long,
  /** 头 4 字节是 `PK\x03\x04`。 */
  val headerOk: Boolean,
  /** 尾部能找到 `PK\x05\x06`（中央目录结束标记）。 */
  val tailOk: Boolean,
) {
  val fileName: String
    get() = file.name

  fun describe(): String =
    "file=$fileName entries=${entryNames.size} bytes=$sizeBytes " +
      "header=$headerOk tail=$tailOk skipped=${skipped.size}"
}

/** 打包失败的三种结局：拒绝、IO 失败、用户取消（取消直接抛 `ReadCancelledException`）。 */
sealed interface BundleOutcome {
  data class Success(val result: BundleResult) : BundleOutcome

  /** 内容为空或总大小超限，未产生任何文件。 */
  data class Rejected(val reason: String) : BundleOutcome

  /** 写盘失败或头尾探测没通过；半成品已删除。 */
  data class Failed(val reason: String) : BundleOutcome
}

/**
 * 最终 ZIP 打包（README §4.5.2 / §4.5.5）。
 *
 * - 只放 PDF：OFD/XML 不分享，容器在分组阶段就已解压，这里拿到的一律是一张 PDF；
 * - 条目名直接用 PDF 原始文件名，不建子文件夹；跨票同名时第二个起加 ` (2)`、` (3)` 后缀；
 * - 打包前先算总大小，超 [maxTotalBytes]（默认 512MB）直接拒绝，不写半个文件；
 * - 流式写入（64KB 缓冲），单条目超 [maxEntryBytes]（默认 40MB）跳过并提示；
 * - 取消或失败一律删掉 `.part` 半成品，成功后再改名成最终文件名；
 * - 写完做头尾探测：头 `PK\x03\x04`、尾 `PK\x05\x06`，任一不过视为失败。
 */
class InvoiceBundler(
  private val invoicesRoot: File,
  private val archivesDir: File,
  private val maxTotalBytes: Long = MAX_TOTAL_BYTES,
  private val maxEntryBytes: Long = MAX_ENTRY_BYTES,
) {

  fun plan(invoices: List<InvoicePreview>): BundlePlan = BundlePlan.of(invoices)

  suspend fun build(
    invoices: List<InvoicePreview>,
    cancellation: ReadCancellation = ReadCancellation(),
  ): BundleOutcome =
    withContext(Dispatchers.IO) {
      val resolved = mutableListOf<Pair<InvoicePreview, File>>()
      val skipped = mutableListOf<String>()
      invoices.forEach { invoice ->
        val file = File(File(invoicesRoot, invoice.stableId), invoice.fileName)
        // 只放 PDF：万一拿到非 PDF（分组阶段理论上不会），不塞进包里。
        val isPdf = file.isFile && file.extension.equals("pdf", ignoreCase = true)
        if (!isPdf) {
          skipped += "${invoice.fileName}（原件缺失，stableId=${invoice.stableId}）"
          Log.w(TAG, "bundle skip missing stableId=${invoice.stableId} file=${invoice.fileName}")
          return@forEach
        }
        resolved += invoice to file
      }

      if (resolved.isEmpty()) {
        return@withContext BundleOutcome.Rejected("没有可打包的 PDF（${skipped.size} 个原件缺失）")
      }

      val plan = BundlePlan.of(resolved.map { it.first })
      val declaredTotal = resolved.sumOf { it.second.length() }
      if (declaredTotal > maxTotalBytes) {
        Log.w(TAG, "bundle rejected bytes=$declaredTotal limit=$maxTotalBytes")
        return@withContext BundleOutcome.Rejected(
          "总大小 ${formatMb(declaredTotal)} 超过上限 ${formatMb(maxTotalBytes)}，已拒绝打包",
        )
      }

      archivesDir.mkdirs()
      val target = File(archivesDir, plan.fileName)
      val part = File(archivesDir, "${plan.fileName}.part")
      if (part.exists()) part.delete()

      try {
        val entryNames = mutableListOf<String>()
        val usedNames = mutableSetOf<String>()
        var writtenBytes = 0L
        ZipOutputStream(BufferedOutputStream(FileOutputStream(part), BUFFER_BYTES)).use { zip ->
          resolved.forEach { (invoice, file) ->
            cancellation.throwIfCancelled()
            val size = file.length()
            if (size > maxEntryBytes) {
              skipped += "${invoice.fileName}（${formatMb(size)} 超过 40MB）"
              Log.w(TAG, "bundle skip oversize file=${invoice.fileName} bytes=$size")
              return@forEach
            }
            val entryName = uniqueEntryName(invoice.fileName, usedNames)
            zip.putNextEntry(ZipEntry(entryName))
            file.inputStream().use { input ->
              val buffer = ByteArray(BUFFER_BYTES)
              while (true) {
                cancellation.throwIfCancelled()
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                zip.write(buffer, 0, read)
                writtenBytes += read
              }
            }
            zip.closeEntry()
            entryNames += entryName
          }
        }
        cancellation.throwIfCancelled()

        val (headerOk, tailOk) = probe(part)
        if (!headerOk || !tailOk) {
          part.delete()
          Log.w(TAG, "bundle probe failed header=$headerOk tail=$tailOk file=${plan.fileName}")
          return@withContext BundleOutcome.Failed(
            "ZIP 头尾探测失败（header=$headerOk tail=$tailOk），已删除文件",
          )
        }

        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
          part.copyTo(target, overwrite = true)
          part.delete()
        }

        val result =
          BundleResult(
            file = target,
            plan = plan,
            entryNames = entryNames,
            skipped = skipped,
            sizeBytes = target.length(),
            headerOk = headerOk,
            tailOk = tailOk,
          )
        Log.i(TAG, "bundle done ${result.describe()} sourceBytes=$writtenBytes")
        skipped.forEach { Log.w(TAG, "bundle skipped: $it") }
        BundleOutcome.Success(result)
      } catch (cancelled: kotlinx.coroutines.CancellationException) {
        part.delete()
        Log.i(TAG, "bundle cancelled，已删除半成品 ${part.name}")
        throw cancelled
      } catch (error: Exception) {
        part.delete()
        Log.w(TAG, "bundle failed: ${error.javaClass.simpleName}: ${error.message}")
        BundleOutcome.Failed("写 ZIP 失败：${error.javaClass.simpleName}")
      }
    }

  /** 同名 PDF 不覆盖：第二份起写成 `名字 (2).pdf`、`名字 (3).pdf`。 */
  private fun uniqueEntryName(fileName: String, used: MutableSet<String>): String {
    if (used.add(fileName)) return fileName
    val dot = fileName.lastIndexOf('.')
    val base = if (dot > 0) fileName.substring(0, dot) else fileName
    val extension = if (dot > 0) fileName.substring(dot) else ""
    var index = 2
    while (true) {
      val candidate = "$base ($index)$extension"
      if (used.add(candidate)) return candidate
      index++
    }
  }

  /** 头 4 字节 `PK\x03\x04`；尾部（最后 64KB）里找 `PK\x05\x06`。 */
  private fun probe(file: File): Pair<Boolean, Boolean> {
    if (!file.isFile || file.length() < 22L) return false to false
    RandomAccessFile(file, "r").use { raf ->
      val header = ByteArray(4)
      raf.seek(0)
      raf.readFully(header)
      val headerOk =
        header[0] == ZIP_LOCAL_HEADER[0] &&
          header[1] == ZIP_LOCAL_HEADER[1] &&
          header[2] == ZIP_LOCAL_HEADER[2] &&
          header[3] == ZIP_LOCAL_HEADER[3]

      val tailLength = minOf(raf.length(), MAX_EOCD_SEARCH).toInt()
      val tail = ByteArray(tailLength)
      raf.seek(raf.length() - tailLength)
      raf.readFully(tail)
      var tailOk = false
      var index = tailLength - 4
      while (index >= 0) {
        if (tail[index] == ZIP_EOCD[0] &&
          tail[index + 1] == ZIP_EOCD[1] &&
          tail[index + 2] == ZIP_EOCD[2] &&
          tail[index + 3] == ZIP_EOCD[3]
        ) {
          tailOk = true
          break
        }
        index--
      }
      return headerOk to tailOk
    }
  }

  companion object {
    const val TAG = "InvoiceBundler"

    /** README §4.5：打包前算总大小，超 512MB 拒绝。 */
    const val MAX_TOTAL_BYTES = 512L * 1024 * 1024

    /** 单附件超过 40MB 跳过并提示。 */
    const val MAX_ENTRY_BYTES = 40L * 1024 * 1024

    private const val BUFFER_BYTES = 64 * 1024

    /** EOCD 最长 22 + 65535 字节注释。 */
    private const val MAX_EOCD_SEARCH = 22L + 65535L

    private val ZIP_LOCAL_HEADER = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val ZIP_EOCD = byteArrayOf(0x50, 0x4B, 0x05, 0x06)

    private fun formatMb(bytes: Long): String =
      BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(1024L * 1024L), 2, java.math.RoundingMode.HALF_UP)
        .toPlainString() + "MB"
  }
}