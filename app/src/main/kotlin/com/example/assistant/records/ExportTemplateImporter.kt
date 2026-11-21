package com.example.assistant.records

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * 从 .xlsx 第一张表的第一行表头导入模板。
 *
 * 只读表头，不解析数据行：
 * - 序号 → AUTO_NUMBER
 * - 内置七字段的 label（或 id）→ FIELD
 * - 其余非空表头 → DEFAULT，默认值为空，保留原表头
 */
object ExportTemplateImporter {
  data class Imported(
    val name: String,
    val columns: List<TemplateColumn>,
  )

  sealed interface Result {
    data class Success(val template: Imported) : Result

    data class Failure(val message: String) : Result
  }

  fun import(fileName: String, bytes: ByteArray): Result {
    if (bytes.isEmpty()) return Result.Failure("文件为空")
    return runCatching {
        val entries = readEntries(bytes)
        val sheet = entries[sheetPath(entries)] ?: return Result.Failure("找不到第一张工作表")
        val shared = entries["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
        val header = firstRow(sheet, shared)
        if (header.isEmpty()) return Result.Failure("第一张表没有表头")
        val columns = header.mapNotNull(::columnFor)
        if (columns.isEmpty()) return Result.Failure("表头没有可用列")
        Result.Success(Imported(name = templateName(fileName), columns = columns))
      }
      .getOrElse { error ->
        Result.Failure("Excel 解析失败：${error.javaClass.simpleName}")
      }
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
    val relationshipId = sheet.getAttribute("r:id")
    val target =
      entries["xl/_rels/workbook.xml.rels"]
        ?.let(::parse)
        ?.getElementsByTagName("Relationship")
        ?.let { nodes ->
          (0 until nodes.length)
            .map { nodes.item(it) as? Element }
            .filterNotNull()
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
      node?.getElementsByTagName("t")?.let { texts ->
        (0 until texts.length).joinToString("") { texts.item(it).textContent.orEmpty() }
      }.orEmpty()
    }
  }

  private fun firstRow(sheet: ByteArray, shared: List<String>): List<String> {
    val document = parse(sheet)
    val row =
      document.getElementsByTagName("row").item(0) as? Element
        ?: return emptyList()
    val cells = row.getElementsByTagName("c")
    val result = mutableListOf<String>()
    for (index in 0 until cells.length) {
      val cell = cells.item(index) as? Element ?: continue
      val text = cellText(cell, shared).trim()
      if (text.isNotEmpty()) result += text
    }
    return result
  }

  private fun cellText(cell: Element, shared: List<String>): String {
    val type = cell.getAttribute("t")
    val value =
      cell.getElementsByTagName("v").item(0)?.textContent
        ?: cell.getElementsByTagName("t").item(0)?.textContent
        ?: ""
    return when (type) {
      "s" -> value.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
      "inlineStr" -> {
        val texts = cell.getElementsByTagName("t")
        (0 until texts.length).joinToString("") { texts.item(it).textContent.orEmpty() }
      }
      else -> value
    }
  }

  private fun columnFor(header: String): TemplateColumn? {
    val title = header.trim()
    if (title.isEmpty()) return null
    if (title == "序号") {
      return TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = title)
    }
    val field =
      RecordFields.BUILT_IN.firstOrNull { it.label == title || it.id == title }
        ?: return TemplateColumn(
          source = TemplateColumnSource.DEFAULT,
          title = title,
          defaultValue = null,
        )
    return TemplateColumn(
      source = TemplateColumnSource.FIELD,
      fieldId = field.id,
      title = title,
      datePattern = if (field.id == RecordFields.DATE) "yyyy-mm-dd" else null,
      moneyFormat = if (field.id == RecordFields.FEE_CENTS) MoneyFormat.TWO_DECIMALS else null,
    )
  }

  private fun templateName(fileName: String): String {
    val base = fileName.substringAfterLast('/').substringAfterLast('\\')
    val name = base.substringBeforeLast('.', base).trim()
    return name.ifBlank { "导入模板" }
  }

  private fun parse(bytes: ByteArray): Document {
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
    return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
  }

  private const val FALLBACK_SHEET = "xl/worksheets/sheet1.xml"
}
