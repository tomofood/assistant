package com.example.assistant.records

import com.example.assistant.export.XlsxCell
import com.example.assistant.export.XlsxWriter
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordWorkbookImporterTest {
  private val headers = RecordExporter.HEADERS

  @Test
  fun `列顺序不同也能按表头精确匹配`() {
    val reordered =
      listOf("费用", "日期", "企业名称", "备注", "地点", "报告类别", "事由")
    val bytes =
      workbook(
        reordered,
        listOf(
          listOf(
            XlsxCell.Money(BigDecimal("12.50")),
            XlsxCell.DateCell(LocalDate.of(2026, 10, 25)),
            XlsxCell.Text("甲公司"),
            XlsxCell.Text("备注一"),
            XlsxCell.Text("车间"),
            XlsxCell.Text(RecordCategory.BOOK),
            XlsxCell.Text("送审"),
          )
        ),
      )

    val row = success(bytes).rows.single()
    assertEquals(LocalDate.of(2026, 10, 25), row.date)
    assertEquals("甲公司", row.company)
    assertEquals("车间", row.location)
    assertEquals(RecordCategory.BOOK, row.category)
    assertEquals("送审", row.reason)
    assertEquals(1250, row.feeCents)
    assertEquals("备注一", row.note)
  }

  @Test
  fun `缺列时按空值和默认值处理`() {
    val bytes = workbook(listOf("企业名称"), listOf(listOf(XlsxCell.Text("乙公司"))))

    val row = success(bytes).rows.single()
    assertEquals(null, row.date)
    assertEquals("乙公司", row.company)
    assertEquals("", row.location)
    assertEquals(RecordCategory.REPORT, row.category)
    assertEquals(RecordReason.PHOTO, row.reason)
    assertEquals(0, row.feeCents)
    assertEquals("", row.note)
  }

  @Test
  fun `表头没有内置字段时报不是工作记录`() {
    val bytes =
      workbook(
        listOf("姓名", "年龄"),
        listOf(listOf(XlsxCell.Text("张三"), XlsxCell.Number(BigDecimal(30)))),
      )

    val result = RecordWorkbookImporter.import(bytes)
    assertEquals(
      RecordWorkbookImporter.Result.Failure(RecordWorkbookImporter.NOT_RECORD_FILE),
      result,
    )
  }

  @Test
  fun `日期不可解析的行跳过并报行号`() {
    val bytes =
      workbook(
        headers,
        listOf(
          row(date = XlsxCell.Text("2026-13-40")),
          row(date = XlsxCell.DateCell(LocalDate.of(2026, 11, 1))),
        ),
      )

    val outcome = success(bytes)
    assertEquals(1, outcome.rows.size)
    assertEquals(1, outcome.skipped.size)
    assertEquals(2, outcome.skipped.single().rowNumber)
    assertTrue(outcome.skipped.single().reason.startsWith("日期"))
  }

  @Test
  fun `企业名称和地点都空的行跳过`() {
    val bytes =
      workbook(
        headers,
        listOf(
          row(date = XlsxCell.DateCell(LocalDate.of(2026, 11, 1))),
          row(
            date = XlsxCell.DateCell(LocalDate.of(2026, 11, 2)),
            company = XlsxCell.Blank,
            location = XlsxCell.Blank,
          ),
        ),
      )

    val outcome = success(bytes)
    assertEquals(1, outcome.rows.size)
    assertEquals(3, outcome.skipped.single().rowNumber)
  }

  @Test
  fun `费用不是数字按 0 并给提示`() {
    val bytes =
      workbook(
        headers,
        listOf(
          row(
            date = XlsxCell.DateCell(LocalDate.of(2026, 11, 1)),
            fee = XlsxCell.Text("待定"),
          )
        ),
      )

    val outcome = success(bytes)
    assertEquals(0, outcome.rows.single().feeCents)
    assertTrue(outcome.skipped.isEmpty())
    assertTrue(outcome.warnings.single().contains("第 2 行"))
    assertTrue(outcome.warnings.single().contains("按 0 导入"))
  }

  @Test
  fun `费用接受货币符号和千分位`() {
    val bytes =
      workbook(
        headers,
        listOf(
          row(
            date = XlsxCell.DateCell(LocalDate.of(2026, 11, 1)),
            fee = XlsxCell.Text("¥1,200.50"),
          )
        ),
      )

    assertEquals(120050, success(bytes).rows.single().feeCents)
  }

  @Test
  fun `合计行和共 N 条行静默跳过`() {
    val bytes =
      workbook(
        headers,
        listOf(
          row(date = XlsxCell.DateCell(LocalDate.of(2026, 11, 1))),
          listOf(
            XlsxCell.Text("合计"),
            XlsxCell.Blank,
            XlsxCell.Blank,
            XlsxCell.Blank,
            XlsxCell.Blank,
            XlsxCell.Money(BigDecimal("10.00")),
            XlsxCell.Blank,
          ),
          listOf(
            XlsxCell.Text("共 1 条"),
            XlsxCell.Blank,
            XlsxCell.Blank,
            XlsxCell.Blank,
            XlsxCell.Blank,
            XlsxCell.Blank,
            XlsxCell.Blank,
          ),
        ),
      )

    val outcome = success(bytes)
    assertEquals(1, outcome.rows.size)
    assertTrue(outcome.skipped.isEmpty())
  }

  @Test
  fun `xls 或加密工作簿明确拒绝`() {
    val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(), 0, 0, 0, 0)
    assertEquals(
      RecordWorkbookImporter.Result.Failure(RecordWorkbookImporter.UNSUPPORTED_FORMAT),
      RecordWorkbookImporter.import(ole),
    )
  }

  @Test
  fun `空文件报错`() {
    assertEquals(
      RecordWorkbookImporter.Result.Failure("文件为空"),
      RecordWorkbookImporter.import(ByteArray(0)),
    )
  }

  @Test
  fun `文本日期接受斜杠格式`() {
    val bytes =
      workbook(
        headers,
        listOf(row(date = XlsxCell.Text("2026/7/4"), company = XlsxCell.Text("丙公司"))),
      )

    assertEquals(LocalDate.of(2026, 7, 4), success(bytes).rows.single().date)
  }

  private fun row(
    date: XlsxCell,
    company: XlsxCell = XlsxCell.Text("甲公司"),
    location: XlsxCell = XlsxCell.Text("现场"),
    category: XlsxCell = XlsxCell.Text(RecordCategory.REPORT),
    reason: XlsxCell = XlsxCell.Text(RecordReason.PHOTO),
    fee: XlsxCell = XlsxCell.Money(BigDecimal("100.00")),
    note: XlsxCell = XlsxCell.Text(""),
  ): List<XlsxCell> = listOf(date, company, location, category, reason, fee, note)

  private fun workbook(headers: List<String>, rows: List<List<XlsxCell>>): ByteArray {
    val file = File.createTempFile("record-import", ".xlsx")
    return try {
      XlsxWriter().write(file, "工作记录", headers, rows)
      file.readBytes()
    } finally {
      file.delete()
    }
  }

  private fun success(bytes: ByteArray): RecordWorkbookImporter.Outcome {
    val result = RecordWorkbookImporter.import(bytes)
    assertTrue("期望解析成功，实际：$result", result is RecordWorkbookImporter.Result.Success)
    return (result as RecordWorkbookImporter.Result.Success).outcome
  }
}
