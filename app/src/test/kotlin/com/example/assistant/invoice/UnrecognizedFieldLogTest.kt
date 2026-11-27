package com.example.assistant.invoice

import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 未识别字段日志的格式与落盘规则（README §4.5.2）。 */
class UnrecognizedFieldLogTest {
  @get:Rule val temp = TemporaryFolder()

  @Test
  fun `CSV 表头与列顺序固定`() {
    val csv =
      UnrecognizedFieldLog.toCsv(
        listOf(
          UnrecognizedFieldEntry(
            fileName = "a.pdf",
            mailSubject = "发票",
            mailDate = LocalDate.of(2026, 11, 20),
            fields = listOf(InvoiceField.PROJECT, InvoiceField.AMOUNT),
            handling = UnrecognizedFieldLog.HANDLING_MANUAL,
          )
        )
      )
    val lines = csv.split("\r\n")
    assertEquals("文件名,邮件标题,邮件日期,未识别字段,处理方法", lines[0])
    assertEquals("a.pdf,发票,2026-11-20,项目、金额,手动补全", lines[1])
  }

  @Test
  fun `含逗号引号换行的值按 RFC4180 转义`() {
    assertEquals("\"a,b\"", UnrecognizedFieldLog.cell("a,b"))
    assertEquals("\"say \"\"hi\"\"\"", UnrecognizedFieldLog.cell("say \"hi\""))
    assertEquals("\"第一行\n第二行\"", UnrecognizedFieldLog.cell("第一行\n第二行"))
    assertEquals("", UnrecognizedFieldLog.cell(null))
    assertEquals("普通", UnrecognizedFieldLog.cell("  普通  "))
  }

  @Test
  fun `按扫描时快照输出并跳过没有快照的票`() {
    val logged =
      InvoicePreview(
        stableId = "h1",
        contentHash = "h1",
        fileName = "a.pdf",
        mailSubject = "邮件标题",
        mailDate = LocalDate.of(2026, 11, 20),
      )
    val untouched = InvoicePreview(stableId = "h2", contentHash = "h2", fileName = "b.pdf")
    val entries =
      UnrecognizedFieldLog.entries(
        invoices = listOf(logged, untouched),
        missingAtScan = mapOf("h1" to listOf(InvoiceField.PROJECT, InvoiceField.SELLER)),
      ) { UnrecognizedFieldLog.HANDLING_NOT_PACKED }

    assertEquals(1, entries.size)
    assertEquals("a.pdf", entries[0].fileName)
    assertEquals("邮件标题", entries[0].mailSubject)
    assertEquals(LocalDate.of(2026, 11, 20), entries[0].mailDate)
    assertEquals(listOf(InvoiceField.PROJECT, InvoiceField.SELLER), entries[0].fields)
    assertEquals(UnrecognizedFieldLog.HANDLING_NOT_PACKED, entries[0].handling)
  }

  @Test
  fun `空 entries 不写文件`() {
    val dir = File(temp.root, "logs")
    assertNull(UnrecognizedFieldLog.write(dir, emptyList()))
    assertTrue(dir.listFiles().isNullOrEmpty())
  }

  @Test
  fun `写入 UTF8 BOM 并只保留最近 10 份`() {
    val dir = File(temp.root, "logs")
    val entry =
      UnrecognizedFieldEntry(
        fileName = "a.pdf",
        mailSubject = "s",
        mailDate = null,
        fields = listOf(InvoiceField.PROJECT),
        handling = UnrecognizedFieldLog.HANDLING_MANUAL,
      )
    val base = LocalDateTime.of(2026, 11, 27, 10, 0, 0)
    repeat(12) { index ->
      UnrecognizedFieldLog.write(dir, listOf(entry), base.plusSeconds(index.toLong()))
    }

    val files = dir.listFiles().orEmpty().sortedBy { it.name }
    assertEquals(UnrecognizedFieldLog.KEEP_FILES, files.size)
    val newest = files.last()
    assertEquals("未识别字段-20261127-100011.csv", newest.name)
    assertTrue(newest.readText(Charsets.UTF_8).startsWith("\uFEFF文件名,"))
  }
}
