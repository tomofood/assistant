package com.example.assistant.records

import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * 从「工作记录」导出的 .xlsx 导入记录（第 23 轮）。
 *
 * 只认第一行表头里**内置七字段的 label**（精确匹配），列顺序任意、缺列允许、多余列忽略；
 * 不猜关键词、不扫描前 12 行、不读模板列标题。表头一个内置字段都没有时判为
 * 「不是工作记录的导出文件」。
 *
 * 行规则：
 * - 日期：Excel 序列号或 `yyyy-MM-dd` / `yyyy/M/d`；空白按 null，非空但解析不出 → 跳过并报行号；
 * - 企业名称与地点都空 → 跳过；
 * - 费用：空白按 0；不是数字 → 按 0 并记一条 warning（不跳过）；
 * - 合计行（任一单元格为「合计」或「共 N 条」）静默跳过。
 *
 * 解析只在内存里做，不写 Room、不落盘；写库由调用方按「替换/合并」决定。
 */
object RecordWorkbookImporter {
  const val NOT_RECORD_FILE = "不是工作记录的导出文件"
  const val UNSUPPORTED_FORMAT = "不支持 .xls 或加密工作簿，请另存为未加密的 .xlsx"

  /** 一条可入库的记录；id 不入文件，实际写库时由 Room 生成。 */
  data class Row(
    val rowNumber: Int,
    val date: LocalDate?,
    val company: String,
    val location: String,
    val category: String,
    val reason: String,
    val feeCents: Int,
    val note: String,
  )

  /** 被跳过的数据行；[reason] 直接用于汇总提示。 */
  data class SkippedRow(val rowNumber: Int, val reason: String)

  data class Outcome(
    val rows: List<Row>,
    val skipped: List<SkippedRow>,
    val warnings: List<String>,
  )

  sealed interface Result {
    data class Success(val outcome: Outcome) : Result

    data class Failure(val message: String) : Result
  }

  fun import(bytes: ByteArray): Result {
    if (bytes.isEmpty()) return Result.Failure("文件为空")
    if (isOleContainer(bytes)) return Result.Failure(UNSUPPORTED_FORMAT)
    if (!isZip(bytes)) return Result.Failure(NOT_RECORD_FILE)

    return try {
      val entries = readEntries(bytes)
      val sheet = entries[sheetPath(entries)] ?: return Result.Failure("找不到第一张工作表")
      val shared = entries["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
      val rows = readRows(sheet, shared)
      val header = rows.firstOrNull { it.number == HEADER_ROW } ?: return Result.Failure(NOT_RECORD_FILE)
      val columns = headerColumns(header)
      if (columns.isEmpty()) return Result.Failure(NOT_RECORD_FILE)
      Result.Success(parseRows(rows.filter { it.number > HEADER_ROW }, columns))
    } catch (error: Exception) {
      Result.Failure("Excel 解析失败：${error.javaClass.simpleName}")
    }
  }

  // ---------------------------------------------------------------- 解析行

  private fun parseRows(rows: List<RowCells>, columns: Map<String, Int>): Outcome {
    val imported = mutableListOf<Row>()
    val skipped = mutableListOf<SkippedRow>()
    val warnings = mutableListOf<String>()

    rows.forEach { row ->
      if (row.isBlank()) return@forEach
      if (isTotalRow(row)) return@forEach

      val dateText = row.text(columns[RecordFields.DATE])
      val date =
        if (dateText.isBlank()) {
          null
        } else {
          parseDate(dateText)
            ?: run {
              skipped += SkippedRow(row.number, "日期「${dateText.take(20)}」无法解析")
              return@forEach
            }
        }

      val company = row.text(columns[RecordFields.COMPANY])
      val location = row.text(columns[RecordFields.LOCATION])
      if (company.isBlank() && location.isBlank()) {
        skipped += SkippedRow(row.number, "企业名称和地点都为空")
        return@forEach
      }

      val feeText = row.text(columns[RecordFields.FEE_CENTS])
      val fee = parseFee(feeText)
      if (fee == null) {
        warnings += "第 ${row.number} 行费用「${feeText.take(20)}」不是数字，按 0 导入"
      }

      imported +=
        Row(
          rowNumber = row.number,
          date = date,
          company = company,
          location = location,
          category = RecordCategory.normalize(row.text(columns[RecordFields.CATEGORY])),
          reason = row.text(columns[RecordFields.REASON]).ifBlank { RecordReason.PHOTO },
          feeCents = fee ?: 0,
          note = row.text(columns[RecordFields.NOTE]),
        )
    }
    return Outcome(rows = imported, skipped = skipped, warnings = warnings)
  }

  /** 表头行里 label → 列下标；同一 label 重复出现时取第一列。 */
  private fun headerColumns(header: RowCells): Map<String, Int> {
    val columns = linkedMapOf<String, Int>()
    header.cells.forEach { (index, text) ->
      val label = text.trim()
      if (label.isEmpty()) return@forEach
      val field = RecordFields.BUILT_IN.firstOrNull { it.label == label } ?: return@forEach
      columns.putIfAbsent(field.id, index)
    }
    return columns
  }

  private fun isTotalRow(row: RowCells): Boolean =
    row.cells.values.any { text ->
      val value = text.trim()
      value == "合计" || TOTAL_ROW.matches(value)
    }

  private fun parseDate(raw: String): LocalDate? {
    val text = raw.trim().removeSuffix("日").removeSuffix("号")
    if (text.isEmpty()) return null
    val serial = text.toBigDecimalOrNull()
    if (serial != null && serial >= BigDecimal.ZERO) {
      val days = serial.toLong()
      if (days <= 0L || days > MAX_SERIAL) return null
      // Excel 的 1900 闰年 bug：序列号 60 以前多算了一天。
      val offset = if (days < 60L) 1L else 0L
      return runCatching { EXCEL_EPOCH.plusDays(days + offset) }.getOrNull()
    }
    return DATE_FORMATS.firstNotNullOfOrNull { format ->
      runCatching { LocalDate.parse(text, format) }.getOrNull()
    }
  }

  private fun parseFee(raw: String): Int? {
    val text =
      raw.trim()
        .removePrefix("¥")
        .removePrefix("￥")
        .replace(",", "")
        .removeSuffix("元")
        .trim()
    if (text.isEmpty()) return 0
    val value = text.toBigDecimalOrNull() ?: return null
    if (value < BigDecimal.ZERO) return null
    return runCatching {
        value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).intValueExact()
      }
      .getOrNull()
  }

  // ---------------------------------------------------------------- OOXML

  private data class Cell(val column: Int, val text: String)

  private data class RowCells(val number: Int, val cells: Map<Int, String>) {
    fun text(column: Int?): String = column?.let { cells[it] }.orEmpty().trim()

    fun isBlank(): Boolean = cells.values.all { it.isBlank() }
  }

  private fun readRows(sheet: ByteArray, shared: List<String>): List<RowCells> {
    val document = parse(sheet)
    val nodes = document.getElementsByTagName("row")
    val result = mutableListOf<RowCells>()
    for (index in 0 until nodes.length) {
      val row = nodes.item(index) as? Element ?: continue
      val number = row.getAttribute("r").toIntOrNull() ?: (index + 1)
      result += RowCells(number, readCells(row, shared))
    }
    return result
  }

  private fun readCells(row: Element, shared: List<String>): Map<Int, String> {
    val nodes = row.getElementsByTagName("c")
    val cells = linkedMapOf<Int, String>()
    var fallback = 0
    for (index in 0 until nodes.length) {
      val cell = nodes.item(index) as? Element ?: continue
      val column = columnIndex(cell.getAttribute("r")) ?: fallback
      fallback = column + 1
      cells[column] = cellText(cell, shared)
    }
    return cells
  }

  private fun cellText(cell: Element, shared: List<String>): String {
    val type = cell.getAttribute("t")
    val value = cell.getElementsByTagName("v").item(0)?.textContent.orEmpty()
    return when (type) {
      "s" -> value.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
      "inlineStr" -> inlineText(cell)
      else -> if (value.isEmpty()) inlineText(cell) else value
    }
  }

  private fun inlineText(cell: Element): String {
    val texts = cell.getElementsByTagName("t")
    return (0 until texts.length).joinToString("") { texts.item(it).textContent.orEmpty() }
  }

  private fun columnIndex(reference: String): Int? {
    val letters = reference.takeWhile { it.isLetter() }
    if (letters.isEmpty()) return null
    var value = 0
    letters.uppercase().forEach { char ->
      if (char !in 'A'..'Z') return null
      value = value * 26 + (char - 'A' + 1)
    }
    return value - 1
  }

  private fun readEntries(bytes: ByteArray): Map<String, ByteArray> {
    val entries = linkedMapOf<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
      while (true) {
        val entry = zip.nextEntry ?: break
        if (!entry.isDirectory) entries[entry.name] = zip.readBytes()
        zip.closeEntry()
      }
    }
    return entries
  }

  private fun sheetPath(entries: Map<String, ByteArray>): String {
    val workbook = entries["xl/workbook.xml"]?.let(::parse) ?: return FALLBACK_SHEET
    val sheet = workbook.getElementsByTagName("sheet").item(0) as? Element
      ?: return FALLBACK_SHEET
    val relationshipId = sheet.getAttribute("r:id").ifBlank {
      sheet.getAttribute("id")
    }
    val target =
      entries["xl/_rels/workbook.xml.rels"]
        ?.let(::parse)
        ?.getElementsByTagName("Relationship")
        ?.let { nodes ->
          (0 until nodes.length)
            .mapNotNull { nodes.item(it) as? Element }
            .firstOrNull { it.getAttribute("Id") == relationshipId }
            ?.getAttribute("Target")
        }
    val normalized =
      target
        ?.trim()
        ?.trimStart('/')
        ?.let { if (it.startsWith("xl/")) it else "xl/$it" }
    return normalized?.takeIf { entries.containsKey(it) } ?: FALLBACK_SHEET
  }

  private fun sharedStrings(bytes: ByteArray): List<String> {
    val document = parse(bytes)
    val nodes = document.getElementsByTagName("si")
    return (0 until nodes.length).map { index ->
      val node = nodes.item(index) as? Element
      if (node == null) "" else inlineText(node)
    }
  }

  private fun parse(bytes: ByteArray): Document {
    val factory = DocumentBuilderFactory.newInstance().apply {
      isNamespaceAware = false
      // 只读本地文件，但仍尽量关掉外部实体；Android 自带解析器可能不认识该 feature。
      runCatching {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
      }
      runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
      runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }
    return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
  }

  private fun isZip(bytes: ByteArray): Boolean =
    bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

  /** .xls 与加密的 OOXML 都是 OLE 复合文档（D0 CF 11 E0）。 */
  private fun isOleContainer(bytes: ByteArray): Boolean =
    bytes.size >= 4 &&
      bytes[0] == 0xD0.toByte() &&
      bytes[1] == 0xCF.toByte() &&
      bytes[2] == 0x11.toByte() &&
      bytes[3] == 0xE0.toByte()

  private const val HEADER_ROW = 1
  private const val FALLBACK_SHEET = "xl/worksheets/sheet1.xml"
  private const val MAX_SERIAL = 2958465L
  private val EXCEL_EPOCH: LocalDate = LocalDate.of(1899, 12, 30)
  private val TOTAL_ROW = Regex("^共\\s*\\d+\\s*条$")
  private val DATE_FORMATS: List<DateTimeFormatter> =
    listOf(
      DateTimeFormatter.ISO_LOCAL_DATE,
      DateTimeFormatter.ofPattern("yyyy/M/d"),
    )
}
