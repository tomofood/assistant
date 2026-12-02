package com.example.assistant.records

import com.example.assistant.export.XlsxWriter
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecordExporterTemplateTest {
  @get:Rule val temp = TemporaryFolder()

  private fun exporter() = RecordExporter(temp.root)

  private fun template(vararg columns: TemplateColumn, showTotals: Boolean = false) =
    ExportTemplate(name = "测试模板", columns = columns.toList(), showTotals = showTotals)

  private fun record(
    id: Long,
    company: String = "甲公司",
    feeCents: Int = 120000,
    date: LocalDate? = LocalDate.of(2026, 11, 21),
  ) = WorkRecord(
    id = id,
    date = date,
    company = company,
    location = "现场",
    category = RecordCategory.REPORT,
    reason = RecordReason.PHOTO,
    feeCents = feeCents,
    note = "备注$id",
  )

  private fun entry(file: File, name: String): String =
    ZipFile(file).use { zip ->
      val item = zip.getEntry(name) ?: error("缺少 $name")
      zip.getInputStream(item).bufferedReader(Charsets.UTF_8).readText()
    }

  @Test
  fun `三列模板自动编号企业默认备注并写合计`() {
    val file =
      exporter().export(
        listOf(record(1), record(2), record(3), record(4), record(5)),
        template(
          TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号"),
          TemplateColumn(
            source = TemplateColumnSource.FIELD,
            fieldId = RecordFields.COMPANY,
            title = "企业名称",
          ),
          TemplateColumn(
            source = TemplateColumnSource.DEFAULT,
            title = "备注列",
            defaultValue = "无",
          ),
          showTotals = true,
        ),
      )

    assertEquals("测试模板.xlsx", file.absolutePath.substringAfterLast(File.separator))
    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    assertTrue(sheet.contains("序号"))
    assertTrue(sheet.contains("企业名称"))
    assertTrue(sheet.contains("备注列"))
    (1..5).forEach { number ->
      assertTrue("缺少序号 $number", sheet.contains("<v>$number</v>"))
    }
    assertTrue("默认值每行都写", sheet.split("无").size >= 6)
    assertTrue("末行第一列合计", sheet.contains("合计"))
    assertTrue("末行共 5 条", sheet.contains("共 5 条"))
    assertTrue("合计行是第 7 行", sheet.contains("r=\"A7\""))
    assertTrue("合计行非费用列写共 N 条", sheet.contains("r=\"B7\""))
  }

  @Test
  fun `合计开关关闭时末行是最后一条数据`() {
    val file =
      exporter().export(
        listOf(record(1), record(2)),
        template(
          TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号"),
          TemplateColumn(
            source = TemplateColumnSource.FIELD,
            fieldId = RecordFields.FEE_CENTS,
            title = "费用",
            moneyFormat = MoneyFormat.TWO_DECIMALS,
          ),
        ),
      )

    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    assertFalse("没有合计文本", sheet.contains("合计"))
    assertFalse("没有共 N 条", sheet.contains("共 2 条"))
    assertTrue("最后一行是第 3 行", sheet.contains("r=\"A3\""))
    assertFalse("不存在第 4 行", sheet.contains("r=\"A4\""))
  }

  @Test
  fun `多个自动编号只有第一列写合计`() {
    val file =
      exporter().export(
        listOf(record(1, feeCents = 120000), record(2, feeCents = 30000)),
        template(
          TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号A"),
          TemplateColumn(
            source = TemplateColumnSource.FIELD,
            fieldId = RecordFields.FEE_CENTS,
            title = "费用",
            moneyFormat = MoneyFormat.CURRENCY,
          ),
          TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号B"),
          TemplateColumn(
            source = TemplateColumnSource.FIELD,
            fieldId = RecordFields.NOTE,
            title = "备注",
          ),
          showTotals = true,
        ),
      )

    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    assertTrue("第一个自动编号末行合计", sheet.contains("r=\"A4\" s=\"0\" t=\"inlineStr\""))
    assertTrue("合计文本", sheet.contains("合计"))
    assertFalse("第二个自动编号末行必须是空", sheet.contains("r=\"C4\""))
    assertTrue("费用求和", sheet.contains("<v>1500.00</v>"))
    assertTrue("非费用列写共 N 条", sheet.contains("共 2 条"))
  }

  @Test
  fun `日期格式和费用格式写进样式表`() {
    val file =
      exporter().export(
        listOf(record(1)),
        template(
          TemplateColumn(
            source = TemplateColumnSource.FIELD,
            fieldId = RecordFields.DATE,
            title = "日期",
            datePattern = "m月d日",
          ),
          TemplateColumn(
            source = TemplateColumnSource.FIELD,
            fieldId = RecordFields.FEE_CENTS,
            title = "费用",
            moneyFormat = MoneyFormat.CURRENCY,
          ),
        ),
      )

    val sheet = entry(file, "xl/worksheets/sheet1.xml")
    val styles = entry(file, "xl/styles.xml")
    assertTrue("日期仍是序列号", sheet.contains("<v>${XlsxWriter().excelSerial(LocalDate.of(2026, 11, 21))}</v>"))
    assertTrue("日期格式码", styles.contains("formatCode=\"m月d日\""))
    assertTrue("金额格式码", styles.contains("formatCode=\"¥#,##0.00\""))
    assertTrue("日期单元格有非默认样式", sheet.contains("r=\"A2\" s=\"2\""))
    assertTrue("金额单元格有非默认样式", sheet.contains("r=\"B2\" s=\"3\""))
  }

  @Test
  fun `模板名作为文件名且同名覆盖`() {
    val sink = exporter()
    val t = template(TemplateColumn(source = TemplateColumnSource.FIELD, fieldId = RecordFields.COMPANY, title = "企业"))
    val first = sink.export(listOf(record(1, company = "第一次")), t)
    val firstBytes = first.readBytes()
    val second = sink.export(listOf(record(2, company = "第二次")), t)

    assertEquals(first.absolutePath, second.absolutePath)
    assertTrue(first.exists())
    assertFalse("旧内容不能残留", firstBytes.contentEquals(second.readBytes()))
    assertTrue(entry(second, "xl/worksheets/sheet1.xml").contains("第二次"))
  }
}
