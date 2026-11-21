package com.example.assistant.records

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

class RecordExporterTest {
  @get:Rule val temp = TemporaryFolder()

  private val fixed = LocalDateTime.of(2026, 11, 21, 9, 8, 7)

  private fun exporter() = RecordExporter(temp.root, now = { fixed })

  private fun record(
    id: Long = 1,
    date: LocalDate? = LocalDate.of(2026, 11, 20),
    company: String = "甲公司",
    location: String = "现场",
    category: String = RecordCategory.BOOK,
    reason: String = "评审会",
    feeCents: Int = 120000,
    note: String = "备注",
  ) = WorkRecord(
    id = id,
    date = date,
    company = company,
    location = location,
    category = category,
    reason = reason,
    feeCents = feeCents,
    note = note,
  )

  private fun entry(file: File, name: String): String =
    ZipFile(file).use { zip ->
      val item = zip.getEntry(name) ?: error("缺少 $name")
      zip.getInputStream(item).bufferedReader(Charsets.UTF_8).readText()
    }

  @Test
  fun `七列且日期写序列号金额写数字`() {
    val file = exporter().export(listOf(record(company = "甲&乙")))

    assertEquals("工作记录-20261121-090807.xlsx", file.name)
    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    RecordExporter.HEADERS.forEach { header -> assertTrue("缺少表头 $header", sheet.contains(header)) }
    listOf("A", "B", "C", "D", "E", "F", "G").forEach { column ->
      assertTrue("缺少表头列 $column", sheet.contains("r=\"$column" + "1\""))
    }

    val serial = XlsxWriter().excelSerial(LocalDate.of(2026, 11, 20))
    assertTrue(sheet.contains("<c r=\"A2\" s=\"") && sheet.contains("<v>$serial</v>"))
    assertTrue("文本必须转义", sheet.contains("甲&amp;乙"))
    assertTrue("费用是数字单元格", sheet.contains("<v>1200.00</v>"))
    assertTrue(sheet.contains("报告书"))
    assertTrue(sheet.contains("评审会"))
  }

  @Test
  fun `空日期写空单元格`() {
    val sheet = entry(exporter().export(listOf(record(date = null))), "xl/worksheets/sheet1.xml")
    assertFalse("日期为空不写单元格", sheet.contains("r=\"A2\""))
    assertTrue(sheet.contains("r=\"B2\""))
  }

  @Test
  fun `同名不覆盖追加序号`() {
    val sink = exporter()
    val first = sink.export(emptyList())
    val second = sink.export(emptyList())
    assertEquals("工作记录-20261121-090807.xlsx", first.name)
    assertEquals("工作记录-20261121-090807-1.xlsx", second.name)
    assertTrue(first.length() > 0 && second.length() > 0)
  }
}
