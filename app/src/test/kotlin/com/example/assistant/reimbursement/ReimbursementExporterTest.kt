package com.example.assistant.reimbursement

import com.example.assistant.export.XlsxWriter
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReimbursementExporterTest {
  @get:Rule val temp = TemporaryFolder()

  private val fixed = LocalDateTime.of(2026, 11, 21, 12, 34, 56)

  private fun exporter() = ReimbursementExporter(temp.root, now = { fixed })

  private fun record(
    key: String,
    number: String? = null,
    date: LocalDate? = null,
    project: String? = null,
    amountCents: Int? = null,
    category: String = "其他",
    note: String = "",
  ) = ReimbursementRecord(
    key = key,
    invoiceNumber = number,
    fileName = "发票.pdf",
    date = date,
    project = project,
    amountCents = amountCents,
    category = category,
    note = note,
  )

  private fun entry(file: File, name: String): String =
    ZipFile(file).use { zip ->
      val item = zip.getEntry(name) ?: error("缺少 $name")
      zip.getInputStream(item).bufferedReader(Charsets.UTF_8).readText()
    }

  @Test
  fun `七列、日期序列号与金额数字`() {
    val file =
      exporter()
        .export(
          listOf(
            record(
              key = "no:1",
              number = "26349120093000419696",
              date = LocalDate.of(2026, 7, 16),
              project = "车票：A&B",
              amountCents = 15300,
              category = "交通运输",
              note = "备注",
            )
          )
        )

    assertEquals("报销统计-20261121-123456.xlsx", file.name)
    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    ReimbursementExporter.HEADERS.forEach { header -> assertTrue(sheet.contains(header)) }
    listOf("A", "B", "C", "D", "E", "F", "G").forEach { column ->
      assertTrue("缺少表头 $column", sheet.contains("r=\"$column" + "1\""))
    }

    assertTrue(sheet.contains("26349120093000419696"))
    assertTrue("文本必须转义", sheet.contains("车票：A&amp;B"))
    val serial = XlsxWriter().excelSerial(LocalDate.of(2026, 7, 16))
    assertTrue(sheet.contains("<c r=\"C2\" s=\"") && sheet.contains("<v>$serial</v>"))
    assertTrue(sheet.contains("<v>153.00</v>"))
    assertTrue(sheet.contains("交通运输"))
    assertTrue(sheet.contains("备注"))
  }

  @Test
  fun `空日期项目金额写空单元格`() {
    val file = exporter().export(listOf(record(key = "no:2")))
    val sheet = entry(file, "xl/worksheets/sheet1.xml")

    assertTrue(sheet.contains("r=\"A2\""))
    assertFalse("号码为空不写单元格", sheet.contains("r=\"B2\""))
    assertFalse("日期为空不写单元格", sheet.contains("r=\"C2\""))
    assertFalse("项目为空不写单元格", sheet.contains("r=\"D2\""))
    assertFalse("金额为空不写单元格", sheet.contains("r=\"E2\""))
    assertTrue(sheet.contains("r=\"F2\""))
    assertTrue(sheet.contains("r=\"G2\""))
  }

  @Test
  fun `同名不覆盖追加序号`() {
    val writer = exporter()
    val first = writer.export(emptyList())
    val second = writer.export(emptyList())

    assertEquals("报销统计-20261121-123456.xlsx", first.name)
    assertEquals("报销统计-20261121-123456-1.xlsx", second.name)
    assertTrue(first.isFile && first.length() > 0)
    assertTrue(second.isFile && second.length() > 0)
  }
}
