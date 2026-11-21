package com.example.assistant.export

import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** README §4.10.4 的 OOXML 规则回归。 */
class ExcelOoxmlTest {
  @get:Rule val temp = TemporaryFolder()

  private val writer = XlsxWriter()

  private fun workbook(cells: List<List<XlsxCell>>, headers: List<String> = listOf("H")): File {
    val file = File(temp.newFolder(), "t.xlsx")
    writer.write(file, "测试", headers, cells)
    return file
  }

  private fun entry(file: File, name: String): String =
    ZipFile(file).use { zip ->
      val item = zip.getEntry(name) ?: error("缺少 $name")
      zip.getInputStream(item).bufferedReader(Charsets.UTF_8).readText()
    }

  private fun styleIndexOf(sheetXml: String, cell: String): Int =
    Regex("""<c r="$cell" s="(\d+)"""").find(sheetXml)?.groupValues?.get(1)?.toInt()
      ?: error("找不到 $cell 的样式索引")

  private fun xfAt(stylesXml: String, index: Int): String {
    val body =
      Regex("""<cellXfs count="\d+">(.*?)</cellXfs>""").find(stylesXml)?.groupValues?.get(1)
        ?: error("找不到 cellXfs")
    return Regex("""<xf [^>]*/>""").findAll(body).map { it.value }.toList()[index]
  }

  @Test
  fun `文本走 inlineStr 并完成转义`() {
    val values = listOf("A&B", "1<2>3", "\"quote\"", "it's", "tab\tok", "bad\u0001char")
    val file = workbook(values.map { listOf(XlsxCell.Text(it)) })
    val sheet = entry(file, "xl/worksheets/sheet1.xml")

    assertTrue(sheet.contains("t=\"inlineStr\""))
    assertTrue(sheet.contains("A&amp;B"))
    assertTrue(sheet.contains("1&lt;2&gt;3"))
    assertTrue(sheet.contains("&quot;quote&quot;"))
    assertTrue(sheet.contains("it&apos;s"))
    assertTrue(sheet.contains("tab\tok"))
    assertTrue("控制字符必须剔除", sheet.contains("badchar"))
    assertFalse(sheet.contains("bad\u0001char"))
  }

  @Test
  fun `日期写序列号并带 number format`() {
    val samples =
      listOf(
        LocalDate.of(1900, 1, 1) to 1L,
        LocalDate.of(2024, 2, 29) to 45351L,
        LocalDate.of(2026, 1, 1) to 46023L,
      )
    val file = workbook(samples.map { listOf(XlsxCell.DateCell(it.first)) })
    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    val styles = entry(file, "xl/styles.xml")

    samples.forEachIndexed { index, (date, serial) ->
      assertEquals(serial, writer.excelSerial(date))
      val cell = "A${index + 2}"
      assertTrue(
        "日期必须是带样式的数字单元格",
        sheet.contains("<c r=\"$cell\" s=\"") && sheet.contains("<v>$serial</v>"),
      )
      val style = styleIndexOf(sheet, cell)
      assertTrue("日期单元格要指向日期格式", xfAt(styles, style).contains("numFmtId=\"164\""))
    }
    assertTrue(styles.contains("formatCode=\"yyyy-mm-dd\""))
  }

  @Test
  fun `金额写数字且 v 保留完整精度`() {
    val values = listOf(BigDecimal("12.34"), BigDecimal("123456789.12"))
    val file = workbook(values.map { listOf(XlsxCell.Money(it)) })
    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    val styles = entry(file, "xl/styles.xml")

    values.forEachIndexed { index, value ->
      val cell = "A${index + 2}"
      assertTrue(sheet.contains("<v>${value.toPlainString()}</v>"))
      val style = styleIndexOf(sheet, cell)
      assertTrue("金额单元格要指向货币格式", xfAt(styles, style).contains("numFmtId=\"165\""))
    }
    assertTrue(styles.contains("formatCode=\"#,##0.00\""))
  }

  @Test
  fun `cellXfs 索引按工作簿现算且 fills 至少两项`() {
    val file =
      workbook(
        listOf(
          listOf(
            XlsxCell.Text("a"),
            XlsxCell.DateCell(LocalDate.of(2026, 7, 16)),
            XlsxCell.Money(BigDecimal("1.00")),
          )
        ),
        headers = listOf("文本", "日期", "金额"),
      )
    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    val styles = entry(file, "xl/styles.xml")

    val fills = Regex("""<fills count="(\d+)">""").find(styles)?.groupValues?.get(1)?.toInt()
    assertTrue("fills 至少两项", (fills ?: 0) >= 2)

    val dateStyle = styleIndexOf(sheet, "B2")
    val moneyStyle = styleIndexOf(sheet, "C2")
    assertTrue("日期与金额必须是不同 xf", dateStyle != moneyStyle)
    assertEquals(0, styleIndexOf(sheet, "A2"))
    assertTrue(xfAt(styles, dateStyle).contains("164"))
    assertTrue(xfAt(styles, moneyStyle).contains("165"))
    assertTrue(styles.contains("<cellXfs count=\"4\">"))
  }

  @Test
  fun `表头加粗冻结首行并生成六个必需部件`() {
    val file = workbook(listOf(listOf(XlsxCell.Text("x"))), headers = listOf("表头"))
    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    val styles = entry(file, "xl/styles.xml")

    assertTrue(sheet.contains("<pane ySplit=\"1\""))
    assertTrue(sheet.contains("<cols>"))
    assertTrue(styles.contains("<b/>"))
    assertTrue(styles.contains("<fgColor rgb=\"FFE8F5E9\"/>"))

    ZipFile(file).use { zip ->
      listOf(
          "[Content_Types].xml",
          "_rels/.rels",
          "xl/workbook.xml",
          "xl/_rels/workbook.xml.rels",
          "xl/styles.xml",
          "xl/worksheets/sheet1.xml",
        )
        .forEach { assertTrue("缺少部件 $it", zip.getEntry(it) != null) }
    }
  }
}
