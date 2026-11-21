package com.example.assistant.reimbursement

import com.example.assistant.export.XlsxCell
import com.example.assistant.export.XlsxWriter
import java.io.File
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 导出接口；测试用假实现捕获记录顺序。 */
fun interface ReimbursementExportSink {
  fun export(records: List<ReimbursementRecord>): File
}

/**
 * 报销台账导出（固定七列）。
 *
 * 列：发票文件名 / 发票号码 / 日期 / 项目 / 金额 / 种类 / 备注。
 * 日期写 Excel 序列号，金额写数字（分 → 元，完整两位小数），文本 inlineStr 转义；
 * 读不出的日期/项目/金额写空单元格，不写「未识别」（保持列的可排序/可求和类型）。
 *
 * 文件名 `报销统计-YYYYMMDD-HHmmss.xlsx`，写到 `files/exports/`；同名不覆盖，追加 `-1/-2`。
 */
class ReimbursementExporter(
  private val exportsDir: File,
  private val writer: XlsxWriter = XlsxWriter(),
  private val now: () -> LocalDateTime = { LocalDateTime.now() },
) : ReimbursementExportSink {
  override fun export(records: List<ReimbursementRecord>): File {
    val file = uniqueFile(now())
    writer.write(file, SHEET_NAME, HEADERS, records.map(::row))
    return file
  }

  private fun row(record: ReimbursementRecord): List<XlsxCell> =
    listOf(
      XlsxCell.Text(record.fileName),
      record.invoiceNumber?.let { XlsxCell.Text(it) } ?: XlsxCell.Blank,
      record.date?.let { XlsxCell.DateCell(it) } ?: XlsxCell.Blank,
      record.project?.let { XlsxCell.Text(it) } ?: XlsxCell.Blank,
      record.amountCents?.let { XlsxCell.Money(BigDecimal.valueOf(it.toLong(), 2)) }
        ?: XlsxCell.Blank,
      XlsxCell.Text(record.category),
      XlsxCell.Text(record.note),
    )

  private fun uniqueFile(time: LocalDateTime): File {
    exportsDir.mkdirs()
    val stamp = time.format(FILE_STAMP)
    var candidate = File(exportsDir, "报销统计-$stamp.xlsx")
    var suffix = 1
    while (candidate.exists()) {
      candidate = File(exportsDir, "报销统计-$stamp-$suffix.xlsx")
      suffix++
    }
    return candidate
  }

  companion object {
    val HEADERS: List<String> =
      listOf("发票文件名", "发票号码", "日期", "项目", "金额", "种类", "备注")

    const val SHEET_NAME = "报销统计"

    private val FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
  }
}
