package com.example.assistant.records

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable

@Serializable
enum class TemplateColumnSource {
  AUTO_NUMBER,
  FIELD,
  DEFAULT,
}

/** 费用显示四档；[excelCode] 直接写进 number format。 */
@Serializable
enum class MoneyFormat(val label: String, val excelCode: String) {
  PLAIN("1200", "0"),
  THOUSANDS("1,200", "#,##0"),
  TWO_DECIMALS("1200.00", "0.00"),
  CURRENCY("¥1,200.00", "¥#,##0.00"),
}

@Serializable
data class TemplateColumn(
  val source: TemplateColumnSource,
  val fieldId: String? = null,
  val defaultValue: String? = null,
  val title: String,
  val datePattern: String? = null,
  val moneyFormat: MoneyFormat? = null,
)

@Serializable
data class ExportTemplate(
  val name: String,
  val columns: List<TemplateColumn>,
  /** 是否在数据行后追加一行合计；默认关闭，模板编辑器可逐项打开。 */
  val showTotals: Boolean = false,
)

@Serializable
data class ExportTemplateDocument(
  val version: Int = 1,
  val templates: List<ExportTemplate> = emptyList(),
)

object DatePatterns {
  /** 常用 Excel 日期格式；下拉里同时显示今天的样例。 */
  val OPTIONS: List<String> =
    listOf(
      "yyyy-mm-dd",
      "yyyy/mm/dd",
      "yyyy/m/d",
      "m月d日",
      "yyyy年M月d日",
      "yyyy",
      "yy",
      "mm",
      "m",
      "dd",
      "d",
    )

  fun sample(pattern: String, today: LocalDate): String {
    val javaPattern =
      pattern
        .replace("yyyy", "yyyy")
        .replace("yy", "yy")
        .replace("mm", "MM")
        .replace("dd", "dd")
        .replace("m", "M")
        .replace("d", "d")
    return runCatching { today.format(DateTimeFormatter.ofPattern(javaPattern)) }
      .getOrDefault(pattern)
  }
}

object ExportTemplates {
  const val DEFAULT_NAME = "工作记录"

  val DEFAULT: ExportTemplate =
    ExportTemplate(
      name = DEFAULT_NAME,
      columns =
        listOf(
          fieldColumn(RecordFields.DATE, "日期", datePattern = "yyyy-mm-dd"),
          fieldColumn(RecordFields.COMPANY, "企业名称"),
          fieldColumn(RecordFields.LOCATION, "地点"),
          fieldColumn(RecordFields.CATEGORY, "报告类别"),
          fieldColumn(RecordFields.REASON, "事由"),
          fieldColumn(RecordFields.FEE_CENTS, "费用", moneyFormat = MoneyFormat.TWO_DECIMALS),
          fieldColumn(RecordFields.NOTE, "备注"),
        ),
      showTotals = false,
    )

  fun fieldDefinition(fieldId: String?): RecordFieldDefinition? =
    RecordFields.BUILT_IN.firstOrNull { it.id == fieldId }

  private fun fieldColumn(
    fieldId: String,
    title: String,
    datePattern: String? = null,
    moneyFormat: MoneyFormat? = null,
  ) = TemplateColumn(
    source = TemplateColumnSource.FIELD,
    fieldId = fieldId,
    title = title,
    datePattern = datePattern,
    moneyFormat = moneyFormat,
  )
}

/** 模板名即文件名；拒绝空名、重名和文件系统非法字符。 */
object ExportTemplateValidation {
  private val ILLEGAL_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

  fun validateName(
    name: String,
    templates: List<ExportTemplate>,
    editingIndex: Int?,
  ): String? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "模板名不能为空"
    if (trimmed.any { it in ILLEGAL_NAME_CHARS }) return "模板名不能包含 / \\ : * ? \" < > |"
    val duplicate =
      templates.withIndex().any { (index, template) ->
        index != editingIndex && template.name.trim().equals(trimmed, ignoreCase = true)
      }
    if (duplicate) return "模板名不能与已有模板重名"
    return null
  }

  fun validateColumn(column: TemplateColumn): String? {
    if (column.title.isBlank()) return "列标题不能为空"
    when (column.source) {
      TemplateColumnSource.AUTO_NUMBER -> {
        if (column.fieldId != null || column.defaultValue != null ||
          column.datePattern != null || column.moneyFormat != null
        ) {
          return "自动编号列不能引用字段、默认值或格式"
        }
      }
      TemplateColumnSource.FIELD -> {
        val field = ExportTemplates.fieldDefinition(column.fieldId)
          ?: return "引用字段无效：${column.fieldId.orEmpty()}"
        if (column.defaultValue != null) return "引用字段列不能填默认值"
        if (column.datePattern != null && field.id != RecordFields.DATE) {
          return "只有日期字段可以配置日期格式"
        }
        if (column.moneyFormat != null && field.id != RecordFields.FEE_CENTS) {
          return "只有费用字段可以配置金额格式"
        }
      }
      TemplateColumnSource.DEFAULT -> {
        if (column.fieldId != null || column.datePattern != null || column.moneyFormat != null) {
          return "默认值列不能引用字段或配置日期/金额格式"
        }
      }
    }
    return null
  }

  fun validate(
    template: ExportTemplate,
    templates: List<ExportTemplate>,
    editingIndex: Int?,
  ): String? {
    validateName(template.name, templates, editingIndex)?.let { return it }
    if (template.columns.isEmpty()) return "至少保留一列"
    template.columns.forEachIndexed { index, column ->
      validateColumn(column)?.let { return "第 ${index + 1} 列：$it" }
    }
    return null
  }
}
