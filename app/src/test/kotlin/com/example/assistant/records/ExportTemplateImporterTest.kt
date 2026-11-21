package com.example.assistant.records

import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExportTemplateImporterTest {
  @get:Rule val temp = TemporaryFolder()

  private fun record(id: Long, company: String = "甲公司") =
    WorkRecord(
      id = id,
      date = LocalDate.of(2026, 11, 21),
      company = company,
      location = "现场",
      category = RecordCategory.REPORT,
      reason = RecordReason.PHOTO,
      feeCents = 120000,
      note = "备注",
    )

  private fun exportTemplate(template: ExportTemplate): ByteArray =
    RecordExporter(temp.root)
      .export(listOf(record(1)), template)
      .readBytes()

  @Test
  fun `序号企业名称和未知表头映射正确`() {
    val bytes =
      exportTemplate(
        ExportTemplate(
          name = "测试模板",
          columns =
            listOf(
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
            ),
        )
      )

    val result = ExportTemplateImporter.import("测试模板.xlsx", bytes)
    assertTrue(result is ExportTemplateImporter.Result.Success)
    val imported = (result as ExportTemplateImporter.Result.Success).template
    assertEquals("测试模板", imported.name)
    assertEquals(3, imported.columns.size)
    assertEquals(TemplateColumnSource.AUTO_NUMBER, imported.columns[0].source)
    assertEquals("序号", imported.columns[0].title)
    assertEquals(TemplateColumnSource.FIELD, imported.columns[1].source)
    assertEquals(RecordFields.COMPANY, imported.columns[1].fieldId)
    assertEquals("企业名称", imported.columns[1].title)
    assertEquals(TemplateColumnSource.DEFAULT, imported.columns[2].source)
    assertEquals("备注列", imported.columns[2].title)
    assertNull("导入的默认值列保持空值", imported.columns[2].defaultValue)
  }

  @Test
  fun `日期费用使用默认格式其余未知表头为空默认列`() {
    val bytes =
      exportTemplate(
        ExportTemplate(
          name = "格式模板",
          columns =
            listOf(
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
              TemplateColumn(source = TemplateColumnSource.DEFAULT, title = "项目名称"),
            ),
        )
      )

    val result = ExportTemplateImporter.import("格式模板.xlsx", bytes)
    val imported = (result as ExportTemplateImporter.Result.Success).template
    assertEquals("yyyy-mm-dd", imported.columns[0].datePattern)
    assertEquals(MoneyFormat.TWO_DECIMALS, imported.columns[1].moneyFormat)
    assertEquals(TemplateColumnSource.DEFAULT, imported.columns[2].source)
    assertNull(imported.columns[2].defaultValue)
  }

  @Test
  fun `文件名作为模板名并去掉扩展名`() {
    val bytes = exportTemplate(ExportTemplate(name = "x", columns = listOf(
      TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号")
    )))
    val result = ExportTemplateImporter.import("C:\\tmp\\我的模板.xlsx", bytes)
    assertEquals(
      "我的模板",
      (result as ExportTemplateImporter.Result.Success).template.name,
    )
  }

  @Test
  fun `空文件和非 xlsx 报错`() {
    assertEquals(
      "文件为空",
      (ExportTemplateImporter.import("a.xlsx", ByteArray(0)) as ExportTemplateImporter.Result.Failure).message,
    )
    assertTrue(
      ExportTemplateImporter.import("a.xlsx", "not a zip".toByteArray()) is
        ExportTemplateImporter.Result.Failure
    )
  }
}
