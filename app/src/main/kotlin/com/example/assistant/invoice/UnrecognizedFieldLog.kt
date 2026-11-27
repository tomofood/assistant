package com.example.assistant.invoice

import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 日志里的一行：一张有未识别字段的发票，以及它是怎么被处理的。 */
data class UnrecognizedFieldEntry(
  val fileName: String,
  val mailSubject: String?,
  val mailDate: LocalDate?,
  /** 扫描阶段缺失的字段（不是最终状态）。 */
  val fields: List<InvoiceField>,
  /** [UnrecognizedFieldLog.HANDLING_MANUAL] 等处理结果。 */
  val handling: String,
)

/**
 * 未识别字段日志（README §4.5.2）。
 *
 * 只负责把内存里的结果整理成 CSV 并落盘，不做任何解析或裁决：
 * - 缺哪些字段由调用方在**扫描结束时**记下（打包后字段已被补全，不能再算）；
 * - 处理方法由调用方按「手动补全 / 已放弃 / 仍缺失 / 未打包」判定。
 *
 * 编码 UTF-8 + BOM、换行 CRLF、按 RFC 4180 转义，Excel 双击即可打开且不乱码。
 */
object UnrecognizedFieldLog {
  const val HEADER = "文件名,邮件标题,邮件日期,未识别字段,处理方法"

  const val HANDLING_MANUAL = "手动补全"
  const val HANDLING_ABANDONED = "已放弃"
  const val HANDLING_STILL_MISSING = "仍缺失"
  const val HANDLING_NOT_PACKED = "未打包"

  private const val FILE_PREFIX = "未识别字段-"
  private const val FILE_SUFFIX = ".csv"
  private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

  /** 保留最近几份日志；更早的在写入时清理。 */
  const val KEEP_FILES = 10

  /**
   * 取出需要记录的发票。
   *
   * [missingAtScan] 的 key 是 `stableId`，value 是扫描结束时缺失的字段；没有记录的票直接跳过。
   * 顺序与 [invoices] 一致，方便和列表对照。
   */
  fun entries(
    invoices: List<InvoicePreview>,
    missingAtScan: Map<String, List<InvoiceField>>,
    handling: (InvoicePreview) -> String,
  ): List<UnrecognizedFieldEntry> =
    invoices.mapNotNull { invoice ->
      val fields = missingAtScan[invoice.stableId] ?: return@mapNotNull null
      UnrecognizedFieldEntry(
        fileName = invoice.fileName,
        mailSubject = invoice.mailSubject,
        mailDate = invoice.mailDate,
        fields = fields,
        handling = handling(invoice),
      )
    }

  fun toCsv(entries: List<UnrecognizedFieldEntry>): String =
    buildString {
      append(HEADER).append("\r\n")
      entries.forEach { entry ->
        append(cell(entry.fileName)).append(',')
        append(cell(entry.mailSubject)).append(',')
        append(cell(entry.mailDate?.toString())).append(',')
        append(cell(entry.fields.joinToString("、") { it.label })).append(',')
        append(cell(entry.handling)).append("\r\n")
      }
    }

  /**
   * 写入 `files/logs/未识别字段-YYYYMMDD-HHmmss.csv`，并只保留最近 [KEEP_FILES] 份。
   *
   * 返回新文件；[entries] 为空时**不写文件**，返回 null（避免生成只有表头的空日志）。
   */
  fun write(
    logsDir: File,
    entries: List<UnrecognizedFieldEntry>,
    now: LocalDateTime = LocalDateTime.now(),
  ): File? {
    if (entries.isEmpty()) return null
    logsDir.mkdirs()
    val file = File(logsDir, "$FILE_PREFIX${STAMP.format(now)}$FILE_SUFFIX")
    file.writeText("\uFEFF" + toCsv(entries), Charsets.UTF_8)
    prune(logsDir)
    return file
  }

  /** 只清理本对象生成的文件，目录里的其它内容一律不动。 */
  private fun prune(logsDir: File) {
    val ours =
      logsDir
        .listFiles()
        ?.filter { it.isFile && it.name.startsWith(FILE_PREFIX) && it.name.endsWith(FILE_SUFFIX) }
        ?.sortedByDescending { it.name }
        .orEmpty()
    ours.drop(KEEP_FILES).forEach { runCatching { it.delete() } }
  }

  /** RFC 4180：含逗号/引号/换行的值用双引号包裹，内部引号翻倍。 */
  internal fun cell(value: String?): String {
    val text = value?.trim().orEmpty()
    val needsQuote = text.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
    return if (needsQuote) "\"" + text.replace("\"", "\"\"") + "\"" else text
  }
}
