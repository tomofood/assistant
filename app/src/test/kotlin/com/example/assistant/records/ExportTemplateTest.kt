package com.example.assistant.records

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportTemplateTest {
  @Test
  fun `默认模板是七列常规顺序`() {
    val template = ExportTemplates.DEFAULT
    assertEquals("工作记录", template.name)
    assertEquals(
      listOf(
        RecordFields.DATE,
        RecordFields.COMPANY,
        RecordFields.LOCATION,
        RecordFields.CATEGORY,
        RecordFields.REASON,
        RecordFields.FEE_CENTS,
        RecordFields.NOTE,
      ),
      template.columns.map { it.fieldId },
    )
    assertTrue(template.columns.all { it.source == TemplateColumnSource.FIELD })
    assertEquals("yyyy-mm-dd", template.columns.first().datePattern)
    assertEquals(MoneyFormat.TWO_DECIMALS, template.columns[5].moneyFormat)
  }

  @Test
  fun `模板名不能为空不能重名不能带文件非法字符`() {
    val templates = listOf(ExportTemplates.DEFAULT)
    assertEquals("模板名不能为空", ExportTemplateValidation.validateName("  ", templates, null))
    assertEquals(
      "模板名不能与已有模板重名",
      ExportTemplateValidation.validateName("工作记录", templates, null),
    )
    assertEquals(
      "模板名不能包含 / \\ : * ? \" < > |",
      ExportTemplateValidation.validateName("a/b", templates, null),
    )
    assertNull(ExportTemplateValidation.validateName("测试模板", templates, null))
    assertNull(ExportTemplateValidation.validateName("工作记录", templates, 0))
  }

  @Test
  fun `列校验`() {
    assertEquals(
      "列标题不能为空",
      ExportTemplateValidation.validateColumn(
        TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = " ")
      ),
    )
    assertEquals(
      "引用字段无效：nope",
      ExportTemplateValidation.validateColumn(
        TemplateColumn(source = TemplateColumnSource.FIELD, fieldId = "nope", title = "坏")
      ),
    )
    assertEquals(
      "只有日期字段可以配置日期格式",
      ExportTemplateValidation.validateColumn(
        TemplateColumn(
          source = TemplateColumnSource.FIELD,
          fieldId = RecordFields.COMPANY,
          title = "企业",
          datePattern = "yyyy",
        )
      ),
    )
    assertEquals(
      "只有费用字段可以配置金额格式",
      ExportTemplateValidation.validateColumn(
        TemplateColumn(
          source = TemplateColumnSource.FIELD,
          fieldId = RecordFields.NOTE,
          title = "备注",
          moneyFormat = MoneyFormat.CURRENCY,
        )
      ),
    )
    assertNull(
      ExportTemplateValidation.validateColumn(
        TemplateColumn(
          source = TemplateColumnSource.FIELD,
          fieldId = RecordFields.DATE,
          title = "日期",
          datePattern = "m月d日",
        )
      )
    )
    assertNull(
      ExportTemplateValidation.validateColumn(
        TemplateColumn(source = TemplateColumnSource.DEFAULT, title = "备注列", defaultValue = "无")
      )
    )
  }

  @Test
  fun `模板校验要求至少一列`() {
    val template = ExportTemplate(name = "空模板", columns = emptyList())
    assertEquals(
      "至少保留一列",
      ExportTemplateValidation.validate(template, listOf(ExportTemplates.DEFAULT), null),
    )
  }

  @Test
  fun `日期格式样例使用今天`() {
    val today = LocalDate.of(2026, 11, 21)
    assertEquals("2026-11-21", DatePatterns.sample("yyyy-mm-dd", today))
    assertEquals("11月21日", DatePatterns.sample("m月d日", today))
  }

  @Test
  fun `费用四档格式码`() {
    assertEquals(listOf("0", "#,##0", "0.00", "¥#,##0.00"), MoneyFormat.entries.map { it.excelCode })
    assertEquals(listOf("1200", "1,200", "1200.00", "¥1,200.00"), MoneyFormat.entries.map { it.label })
  }
}
