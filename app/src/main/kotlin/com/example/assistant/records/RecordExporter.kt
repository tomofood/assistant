package com.example.assistant.records

import com.example.assistant.export.XlsxCell
import com.example.assistant.export.XlsxWriter
import java.io.File
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 导出接口；测试用假实现捕获导出的行。 */
interface RecordExportSink {
  fun export(records: List<WorkRecord>): File

  /** 模板导出；测试替身可以退回旧实现。 */
  fun export(records: List<WorkRecord>, template: ExportTemplate): File = export(records)
}

/**
 * 工作记录导出（复用 [XlsxWriter]）。
 *
 * [export] 保留旧的时间戳文件名，供历史测试/调用使用；
 * [export] + template 用模板名作为文件名，同名覆盖，按模板列生成。
 */
class RecordExporter(
  private val exportsDir: File,
  private val writer: XlsxWriter = XlsxWriter(),
  private val now: () -> LocalDateTime = { LocalDateTime.now() },
) : RecordExportSink {
  override fun export(records: List<WorkRecord>): File {
    val file = uniqueFile(now())
    writer.write(file, SHEET_NAME, HEADERS, records.map(::row))
    return file
  }

  override fun export(records: List<WorkRecord>, template: ExportTemplate): File {
    val file = File(exportsDir, "${template.name}.xlsx")
    val dataRows: List<List<XlsxCell>> =
      records.mapIndexed { index, record -> templateRow(index, record, template) }
    val rows: List<List<XlsxCell>> =
      if (template.showTotals) dataRows + listOf(totalRow(records, template)) else dataRows
    writer.write(
      file = file,
      sheetName = template.name,
      headers = template.columns.map { it.title },
      rows = rows,
    )
    return file
  }

  private fun templateRow(
    index: Int,
    record: WorkRecord,
    template: ExportTemplate,
  ): List<XlsxCell> =
    template.columns.map { column ->
      when (column.source) {
        TemplateColumnSource.AUTO_NUMBER -> XlsxCell.Number(BigDecimal.valueOf((index + 1).toLong()))
        TemplateColumnSource.DEFAULT ->
          column.defaultValue?.takeIf { it.isNotEmpty() }
            ?.let(XlsxCell::Text)
            ?: XlsxCell.Blank
        TemplateColumnSource.FIELD -> fieldCell(record, column)
      }
    }

  private fun fieldCell(record: WorkRecord, column: TemplateColumn): XlsxCell =
    when (column.fieldId) {
      RecordFields.DATE -> {
        val date = record.date
        if (date == null) XlsxCell.Blank
        else XlsxCell.DateCell(date, column.datePattern?.takeIf { it.isNotBlank() })
      }
      RecordFields.COMPANY -> XlsxCell.Text(record.company)
      RecordFields.LOCATION -> XlsxCell.Text(record.location)
      RecordFields.CATEGORY -> XlsxCell.Text(record.category)
      RecordFields.REASON -> XlsxCell.Text(record.reason)
      RecordFields.FEE_CENTS ->
        XlsxCell.Money(
          BigDecimal.valueOf(record.feeCents.toLong(), 2),
          column.moneyFormat?.excelCode,
        )
      RecordFields.NOTE -> XlsxCell.Text(record.note)
      else -> XlsxCell.Blank
    }

  /**
   * 末行合计（仅 [ExportTemplate.showTotals] 打开时追加）：
   * - 第一个 AUTO_NUMBER 写“合计”，其余 AUTO_NUMBER 留空；
   * - 第一个非费用、非自动编号列写“共 N 条”；
   * - 每个费用列按分求和后写数字；
   * - 没有合适列就留空。
   */
  private fun totalRow(records: List<WorkRecord>, template: ExportTemplate): List<XlsxCell> {
    val firstNonFeeNonAuto =
      template.columns.indexOfFirst { column ->
        column.source != TemplateColumnSource.AUTO_NUMBER &&
          !(column.source == TemplateColumnSource.FIELD &&
            column.fieldId == RecordFields.FEE_CENTS)
      }
    var autoWritten = false
    val totalCents = records.sumOf { it.feeCents.toLong() }
    return template.columns.mapIndexed { index, column ->
      when {
        column.source == TemplateColumnSource.AUTO_NUMBER -> {
          if (!autoWritten) {
            autoWritten = true
            XlsxCell.Text("合计")
          } else {
            XlsxCell.Blank
          }
        }
        column.source == TemplateColumnSource.FIELD &&
          column.fieldId == RecordFields.FEE_CENTS ->
          XlsxCell.Money(BigDecimal.valueOf(totalCents, 2), column.moneyFormat?.excelCode)
        index == firstNonFeeNonAuto -> XlsxCell.Text("共 ${records.size} 条")
        else -> XlsxCell.Blank
      }
    }
  }

  private fun row(record: WorkRecord): List<XlsxCell> =
    listOf(
      record.date?.let { XlsxCell.DateCell(it) } ?: XlsxCell.Blank,
      XlsxCell.Text(record.company),
      XlsxCell.Text(record.location),
      XlsxCell.Text(record.category),
      XlsxCell.Text(record.reason),
      XlsxCell.Money(BigDecimal.valueOf(record.feeCents.toLong(), 2)),
      XlsxCell.Text(record.note),
    )

  private fun uniqueFile(time: LocalDateTime): File {
    exportsDir.mkdirs()
    val stamp = time.format(FILE_STAMP)
    var candidate = File(exportsDir, "工作记录-$stamp.xlsx")
    var suffix = 1
    while (candidate.exists()) {
      candidate = File(exportsDir, "工作记录-$stamp-$suffix.xlsx")
      suffix++
    }
    return candidate
  }

  companion object {
    val HEADERS: List<String> = listOf("日期", "企业名称", "地点", "报告类别", "事由", "费用", "备注")

    const val SHEET_NAME = "工作记录"

    private val FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
  }
}
