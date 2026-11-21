package com.example.assistant.export

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 单元格类型；写入时分别落到 inlineStr / 数字 / 日期序列号。 */
sealed interface XlsxCell {
  data class Text(val value: String) : XlsxCell

  /** 普通数字，保留 [value] 的完整精度。 */
  data class Number(val value: BigDecimal) : XlsxCell

  /** 金额：数字单元格 + 货币 number format。 */
  data class Money(val value: BigDecimal, val formatCode: String? = null) : XlsxCell

  /** 日期：Excel 序列号 + 日期 number format。 */
  data class DateCell(val value: LocalDate, val formatCode: String? = null) : XlsxCell

  /** 空单元格；整格省略。 */
  data object Blank : XlsxCell
}

/**
 * 最小 OOXML（.xlsx）写入器。这是本工程第一份 XlsxWriter，后续统计模块可直接复用。
 *
 * 规则（README §4.10.4）：
 * - 日期写 Excel 序列号 + number format，不写文本；
 * - 金额写数字，`<v>` 保留完整精度；
 * - 文本用 `t="inlineStr"`，转义 `& < > " '` 并剔除 XML 禁用控制字符；
 * - `cellXfs` 索引由 [StyleBook] 按本工作簿实际格式现算，不硬编码；
 * - `fills` 至少两项（none + gray125），表头另加一项实色填充；
 * - 表头加粗、冻结首行、按内容自适应列宽（汉字按 2 宽，夹 [8,55]）。
 */
class XlsxWriter(
  private val dateFormatCode: String = "yyyy-mm-dd",
  private val moneyFormatCode: String = "#,##0.00",
) {
  fun write(
    file: File,
    sheetName: String,
    headers: List<String>,
    rows: List<List<XlsxCell>>,
  ) {
    val styleBook = StyleBook(dateFormatCode, moneyFormatCode)
    val safeName = sanitizeSheetName(sheetName)
    val widths = columnWidths(headers, rows)
    // 先构建 sheet，styleFor() 会按单元格格式注册 number format；再写 styles.xml。
    val sheet = sheetXml(headers, rows, widths, styleBook)
    val parent = file.parentFile ?: throw IllegalArgumentException("导出文件没有父目录")
    parent.mkdirs()
    val part = File(parent, "${file.name}.part")
    if (part.exists()) part.delete()

    try {
      ZipOutputStream(BufferedOutputStream(FileOutputStream(part), BUFFER)).use { zip ->
        put(zip, "[Content_Types].xml", contentTypes())
        put(zip, "_rels/.rels", rootRels())
        put(zip, "xl/workbook.xml", workbookXml(safeName))
        put(zip, "xl/_rels/workbook.xml.rels", workbookRels())
        put(zip, "xl/styles.xml", styleBook.xml())
        put(zip, "xl/worksheets/sheet1.xml", sheet)
      }
      if (file.exists()) file.delete()
      if (!part.renameTo(file)) {
        part.copyTo(file, overwrite = true)
        part.delete()
      }
    } catch (error: Exception) {
      part.delete()
      throw error
    }
  }

  // ---------------------------------------------------------------- sheet

  private fun sheetXml(
    headers: List<String>,
    rows: List<List<XlsxCell>>,
    widths: List<Int>,
    styles: StyleBook,
  ): String {
    val xml = StringBuilder(4096)
    xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
    xml.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
    xml.append("<sheetViews><sheetView workbookViewId=\"0\">")
    xml.append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>")
    xml.append("</sheetView></sheetViews>")
    xml.append("<cols>")
    widths.forEachIndexed { index, width ->
      xml.append("<col min=\"${index + 1}\" max=\"${index + 1}\" width=\"$width\" customWidth=\"1\"/>")
    }
    xml.append("</cols><sheetData>")

    xml.append("<row r=\"1\">")
    headers.forEachIndexed { column, header ->
      xml.append(
        cellXml(
          column = column,
          row = 1,
          value = XlsxCell.Text(header),
          styleIndex = styles.headerXf,
        ),
      )
    }
    xml.append("</row>")

    rows.forEachIndexed { rowIndex, row ->
      val rowNumber = rowIndex + 2
      xml.append("<row r=\"$rowNumber\">")
      row.forEachIndexed { column, value ->
        xml.append(
          cellXml(
            column = column,
            row = rowNumber,
            value = value,
            styleIndex = styles.styleFor(value),
          ),
        )
      }
      xml.append("</row>")
    }

    xml.append("</sheetData></worksheet>")
    return xml.toString()
  }

  private fun cellXml(column: Int, row: Int, value: XlsxCell, styleIndex: Int): String {
    if (value is XlsxCell.Blank) return ""
    val reference = "${columnName(column)}$row"
    val style = " s=\"$styleIndex\""
    return when (value) {
      is XlsxCell.Text ->
        "<c r=\"$reference\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">" +
          escapeText(value.value) +
          "</t></is></c>"
      is XlsxCell.Number -> "<c r=\"$reference\"$style><v>${value.value.toPlainString()}</v></c>"
      is XlsxCell.Money -> "<c r=\"$reference\"$style><v>${value.value.toPlainString()}</v></c>"
      is XlsxCell.DateCell ->
        "<c r=\"$reference\"$style><v>${excelSerial(value.value)}</v></c>"
      XlsxCell.Blank -> ""
    }
  }

  private fun columnWidths(headers: List<String>, rows: List<List<XlsxCell>>): List<Int> {
    val columnCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)
    return (0 until columnCount).map { column ->
      var maxWidth = headers.getOrNull(column)?.let(::displayWidth) ?: 0
      rows.forEach { row ->
        val width =
          when (val cell = row.getOrNull(column)) {
            is XlsxCell.Text -> displayWidth(cell.value)
            is XlsxCell.Number -> cell.value.toPlainString().length
            is XlsxCell.Money -> formattedMoneyWidth(cell.value)
            is XlsxCell.DateCell -> 10
            XlsxCell.Blank, null -> 0
          }
        if (width > maxWidth) maxWidth = width
      }
      (maxWidth + 2).coerceIn(MIN_COLUMN_WIDTH, MAX_COLUMN_WIDTH)
    }
  }

  private fun formattedMoneyWidth(value: BigDecimal): Int {
    val plain = value.toPlainString()
    val integerDigits = plain.substringBefore('.').length
    return plain.length + integerDigits / 3
  }

  /** 汉字/全角按 2 宽，ASCII 按 1 宽。 */
  private fun displayWidth(text: String): Int {
    var width = 0
    var index = 0
    while (index < text.length) {
      val codePoint = text.codePointAt(index)
      width += if (isWide(codePoint)) 2 else 1
      index += Character.charCount(codePoint)
    }
    return width
  }

  private fun isWide(codePoint: Int): Boolean =
    codePoint in 0x1100..0x115F ||
      codePoint in 0x2E80..0xA4CF ||
      codePoint in 0xAC00..0xD7A3 ||
      codePoint in 0xF900..0xFAFF ||
      codePoint in 0xFE30..0xFE4F ||
      codePoint in 0xFF00..0xFF60 ||
      codePoint in 0xFFE0..0xFFE6 ||
      codePoint in 0x20000..0x3FFFD

  // ---------------------------------------------------------------- package parts

  private fun contentTypes(): String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
      "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
      "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
      "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
      "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
      "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
      "</Types>"

  private fun rootRels(): String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
      "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
      "</Relationships>"

  private fun workbookXml(sheetName: String): String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" " +
      "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
      "<sheets><sheet name=\"${escapeText(sheetName)}\" sheetId=\"1\" r:id=\"rId1\"/></sheets>" +
      "</workbook>"

  private fun workbookRels(): String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
      "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
      "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
      "</Relationships>"

  private fun put(zip: ZipOutputStream, name: String, content: String) {
    zip.putNextEntry(ZipEntry(name))
    zip.write(content.toByteArray(Charsets.UTF_8))
    zip.closeEntry()
  }

  // ---------------------------------------------------------------- helpers

  /**
   * Excel 1900 日期系统：1900-01-01 = 1，且包含虚构的 1900-02-29。
   * 1899-12-30 起算对现代日期成立；1900-03-01 之前要减 1。
   */
  internal fun excelSerial(date: LocalDate): Long {
    val days = ChronoUnit.DAYS.between(EXCEL_EPOCH, date)
    return if (date.isBefore(LocalDate.of(1900, 3, 1))) days - 1 else days
  }

  internal fun escapeText(value: String): String {
    val sanitized = stripInvalidXmlChars(value)
    return sanitized
      .replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
      .replace("'", "&apos;")
  }

  private fun stripInvalidXmlChars(value: String): String {
    val builder = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
      val codePoint = value.codePointAt(index)
      val valid =
        codePoint == 0x9 ||
          codePoint == 0xA ||
          codePoint == 0xD ||
          codePoint in 0x20..0xD7FF ||
          codePoint in 0xE000..0xFFFD ||
          codePoint in 0x10000..0x10FFFF
      if (valid) builder.appendCodePoint(codePoint)
      index += Character.charCount(codePoint)
    }
    return builder.toString()
  }

  private fun sanitizeSheetName(name: String): String {
    val cleaned =
      name
        .map { if (it in "[]:*?/" || it.code == 0x5C) '_' else it }
        .joinToString("")
        .trim()
        .ifEmpty { "Sheet1" }
    return cleaned.take(31)
  }

  private fun columnName(index: Int): String {
    var value = index
    val builder = StringBuilder()
    while (true) {
      builder.append(('A'.code + value % 26).toChar())
      value = value / 26 - 1
      if (value < 0) break
    }
    return builder.reverse().toString()
  }

  /** 样式索引现算：index 0 固定默认，其余按 append 顺序取号。 */
  private class StyleBook(
    private val defaultDateFormat: String,
    private val defaultMoneyFormat: String,
  ) {
    private val xfs = mutableListOf<String>()
    private val numFmtIds = LinkedHashMap<String, Int>()
    private val xfByFormat = HashMap<String, Int>()
    val headerXf: Int

    init {
      // index 0 必须是默认格式。
      xfs += "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
      headerXf =
        add(
          "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" " +
            "applyFont=\"1\" applyFill=\"1\"/>",
        )
      register(defaultDateFormat)
      register(defaultMoneyFormat)
    }

    private fun register(formatCode: String) {
      numFmtIds.getOrPut(formatCode) { DATE_FORMAT_ID + numFmtIds.size }
    }

    private fun xfFor(formatCode: String): Int {
      register(formatCode)
      return xfByFormat.getOrPut(formatCode) {
        add(
          "<xf numFmtId=\"${numFmtIds.getValue(formatCode)}\" fontId=\"0\" fillId=\"0\" " +
            "borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>",
        )
      }
    }

    private fun add(xf: String): Int {
      xfs += xf
      return xfs.size - 1
    }

    fun styleFor(cell: XlsxCell): Int =
      when (cell) {
        is XlsxCell.DateCell ->
          xfFor(cell.formatCode?.takeIf { it.isNotBlank() } ?: defaultDateFormat)
        is XlsxCell.Money ->
          xfFor(cell.formatCode?.takeIf { it.isNotBlank() } ?: defaultMoneyFormat)
        else -> 0
      }

    fun xml(): String =
      "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
        "<numFmts count=\"${numFmtIds.size}\">" +
        numFmtIds.entries.joinToString("") { (code, id) ->
          "<numFmt numFmtId=\"$id\" formatCode=\"${escape(code)}\"/>"
        } +
        "</numFmts>" +
        "<fonts count=\"2\">" +
        "<font><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
        "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
        "</fonts>" +
        "<fills count=\"3\">" +
        "<fill><patternFill patternType=\"none\"/></fill>" +
        "<fill><patternFill patternType=\"gray125\"/></fill>" +
        "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE8F5E9\"/><bgColor indexed=\"64\"/></patternFill></fill>" +
        "</fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
        "<cellXfs count=\"${xfs.size}\">" +
        xfs.joinToString("") +
        "</cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
        "</styleSheet>"

    private fun escape(value: String): String =
      value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
  }

  private companion object {
    const val BUFFER = 64 * 1024
    const val MIN_COLUMN_WIDTH = 8
    const val MAX_COLUMN_WIDTH = 55
    const val DATE_FORMAT_ID = 164
    val EXCEL_EPOCH: LocalDate = LocalDate.of(1899, 12, 30)
  }
}
